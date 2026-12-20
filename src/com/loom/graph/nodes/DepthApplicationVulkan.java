package com.loom.graph.nodes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import com.loom.gpu.VulkanCompute;

/**
 * Vulkan compute rasterizer for {@link DepthApplicationSupport}'s mesh, running
 * depth_application.spv. Integer arithmetic makes its pixels identical to the
 * CPU path. If Vulkan is missing or lacks 64-bit shader integers,
 * {@link #shared()} returns null and callers stay on the CPU. Set
 * {@code -Dloom.depth.gpu=false} (or {@code -Dloom.gpu=false}) to force the CPU.
 */
final class DepthApplicationVulkan {
    private static final String SHADER = "depth_application.spv";
    private static final int LOCAL_SIZE = 16;
    /** Frames in flight: one fills on the CPU while another renders. */
    private static final int MAX_SLOTS = 2;
    // Bindings 0-3 are per-vertex inputs (x, y, depth, color); 4-6 are
    // per-pixel z-buffer, winning triangle and output.
    private static final int BINDINGS = 7;
    private static final int ZBUF = 4, WINNER = 5, OUTPUT = 6;

    private static DepthApplicationVulkan shared;
    private static Throwable failure;

    /** The shared rasterizer, or null when the GPU path is disabled or unusable. */
    static synchronized DepthApplicationVulkan shared() {
        if (!Boolean.parseBoolean(System.getProperty("loom.depth.gpu", "true"))) {
            return null;
        }
        if (shared == null && failure == null) {
            VulkanCompute gpu = VulkanCompute.shared();
            if (gpu == null) {
                return null;
            }
            try {
                if (!gpu.hasInt64()) {
                    throw new IllegalStateException(gpu.deviceName() + " lacks 64-bit shader integers");
                }
                shared = new DepthApplicationVulkan(gpu);
            } catch (Throwable t) {
                failure = t;
                System.err.println("[Loom] Vulkan depth application unavailable, using CPU: " + t);
            }
        }
        return shared;
    }

    private final VulkanCompute gpu;
    private final VulkanCompute.Kernel kernel;
    private final ArrayDeque<Slot> idle = new ArrayDeque<>();
    private int slotCount;
    private volatile boolean disabled;

    private DepthApplicationVulkan(VulkanCompute gpu) throws java.io.IOException {
        this.gpu = gpu;
        this.kernel = gpu.kernel(DepthApplicationVulkan.class, SHADER, BINDINGS, 3);
    }

    /**
     * Rasterizes {@code mesh} into {@code out} exactly as
     * {@link DepthApplicationSupport#rasterize} would. Safe to call from several
     * threads; at most {@value #MAX_SLOTS} frames are on the GPU at once.
     */
    void rasterize(DepthApplicationSupport.Mesh mesh, int[] out) {
        if (disabled) {
            throw new IllegalStateException("GPU disabled after an earlier failure");
        }
        int pixels = mesh.width() * mesh.height();
        if ((long) pixels * Integer.BYTES > gpu.maxBufferBytes()) {
            throw new IllegalStateException("Frame exceeds the GPU's storage buffer limit");
        }
        Slot slot = null;
        boolean healthy = false;
        try {
            slot = acquire(pixels);
            slot.run(mesh, out);
            healthy = true;
        } catch (RuntimeException e) {
            disable(e);
            throw e;
        } finally {
            if (slot != null) {
                release(slot, healthy);
            }
        }
    }

    /** Stops offering this rasterizer after a failure, reporting it once. */
    private void disable(Throwable cause) {
        synchronized (DepthApplicationVulkan.class) {
            if (disabled) {
                return;
            }
            disabled = true;
            if (shared == this) {
                shared = null;
                failure = cause;
            }
        }
        System.err.println("[Loom] Vulkan depth application failed, using CPU from now on: " + cause);
    }

    /** Frees idle frame buffers; the device and pipeline stay for the next run. */
    void trim() {
        List<Slot> freed = new ArrayList<>();
        synchronized (idle) {
            freed.addAll(idle);
            slotCount -= idle.size();
            idle.clear();
            idle.notifyAll();
        }
        freed.forEach(Slot::close);
    }

    private Slot acquire(int pixels) {
        Slot slot = null;
        synchronized (idle) {
            while (idle.isEmpty() && slotCount >= MAX_SLOTS) {
                try {
                    idle.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted waiting for the GPU", e);
                }
            }
            if (!idle.isEmpty()) {
                slot = idle.pop();
            } else {
                slotCount++;
            }
        }
        if (slot != null && slot.capacity >= pixels) {
            return slot;
        }
        if (slot != null) {
            slot.close();
        }
        try {
            return new Slot(pixels);
        } catch (RuntimeException | Error e) {
            synchronized (idle) {
                slotCount--;
                idle.notifyAll();
            }
            throw e;
        }
    }

    private void release(Slot slot, boolean healthy) {
        if (!healthy) {
            slot.close();
        }
        synchronized (idle) {
            if (healthy) {
                idle.push(slot);
            } else {
                slotCount--;
            }
            idle.notifyAll();
        }
    }

    /** One frame's buffers and job. */
    private final class Slot implements AutoCloseable {
        final int capacity;
        final VulkanCompute.Buffer[] buffers = new VulkanCompute.Buffer[BINDINGS];
        VulkanCompute.Job job;

        Slot(int capacity) {
            this.capacity = capacity;
            try {
                for (int i = 0; i < BINDINGS; i++) {
                    buffers[i] = gpu.buffer((long) capacity * Integer.BYTES);
                }
                job = kernel.job(buffers);
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }

        void run(DepthApplicationSupport.Mesh mesh, int[] out) {
            int w = mesh.width(), h = mesh.height(), pixels = w * h;
            buffers[0].ints().put(mesh.vx(), 0, pixels);
            buffers[1].ints().put(mesh.vy(), 0, pixels);
            buffers[2].ints().put(mesh.depth(), 0, pixels);
            buffers[3].ints().put(mesh.color(), 0, pixels);
            long bytes = (long) pixels * Integer.BYTES;
            int quadGroupsX = VulkanCompute.groups(w - 1, LOCAL_SIZE);
            int quadGroupsY = VulkanCompute.groups(h - 1, LOCAL_SIZE);
            job.run(r -> {
                r.fill(ZBUF, bytes, 0).fill(WINNER, bytes, 0).barrier();
                r.push(w, h, 0).dispatch(quadGroupsX, quadGroupsY, 1).barrier();
                r.push(w, h, 1).dispatch(quadGroupsX, quadGroupsY, 1).barrier();
                r.push(w, h, 2).dispatch(VulkanCompute.groups(w, LOCAL_SIZE), VulkanCompute.groups(h, LOCAL_SIZE), 1);
            });
            buffers[OUTPUT].ints().get(out, 0, pixels);
        }

        @Override
        public void close() {
            if (job != null) {
                job.close();
            }
            for (VulkanCompute.Buffer buffer : buffers) {
                if (buffer != null) {
                    buffer.close();
                }
            }
        }
    }
}
