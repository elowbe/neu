package com.loom.gpu;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.KHRPortabilityEnumeration.VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR;
import static org.lwjgl.vulkan.KHRPortabilityEnumeration.VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME;
import static org.lwjgl.vulkan.VK10.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

/**
 * Process-wide headless Vulkan compute device for Loom's GPU nodes. Created
 * lazily; when Vulkan is missing (or {@code -Dloom.gpu=false}) {@link #shared()}
 * returns null and callers use their CPU path.
 *
 * <p>Usage: load a {@link Kernel} from a packaged SPIR-V resource, allocate
 * host-visible {@link Buffer}s, bind them in a {@link Job} and {@link Job#run}
 * it. Buffers are mapped persistently, so callers read and write them in place.
 */
public final class VulkanCompute {
    private static VulkanCompute shared;
    private static Throwable failure;

    /** The shared device, or null when the GPU is disabled or unusable. */
    public static synchronized VulkanCompute shared() {
        if (!Boolean.parseBoolean(System.getProperty("loom.gpu", "true"))) {
            return null;
        }
        if (shared == null && failure == null) {
            try {
                shared = new VulkanCompute();
            } catch (Throwable t) {
                failure = t;
                System.err.println("[Loom] Vulkan compute unavailable, using CPU: " + t);
            }
        }
        return shared;
    }

    // Assigned once by the constructor; not final so a failed constructor can
    // release whatever it had created.
    private VkInstance instance;
    private VkDevice device;
    private VkQueue queue;
    private int queueFamily;
    private VkPhysicalDeviceMemoryProperties memoryProperties;
    private long maxBufferBytes;
    private boolean int64;
    private String deviceName;
    private final Object queueLock = new Object();

    private VulkanCompute() {
        try {
            VK.getFunctionProvider();
        } catch (IllegalStateException notCreated) {
            VK.create();
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // ---- instance (portability enumeration when MoltenVK sits behind a loader)
            boolean portability = instanceExtensions(stack).contains(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
            VkApplicationInfo app = VkApplicationInfo.calloc(stack).sType$Default()
                    .pApplicationName(stack.UTF8("Loom")).pEngineName(stack.UTF8("Loom"))
                    .apiVersion(VK_API_VERSION_1_0);
            VkInstanceCreateInfo ici = VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(app);
            if (portability) {
                ici.flags(VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR)
                        .ppEnabledExtensionNames(stack.pointers(stack.UTF8(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME)));
            }
            PointerBuffer pInstance = stack.mallocPointer(1);
            check(vkCreateInstance(ici, null, pInstance), "vkCreateInstance");
            instance = new VkInstance(pInstance.get(0), ici);

            try {
                // ---- physical device: prefer discrete over integrated; software
                // (CPU-type) devices would only be slower than the Java paths.
                IntBuffer count = stack.mallocInt(1);
                check(vkEnumeratePhysicalDevices(instance, count, null), "vkEnumeratePhysicalDevices");
                PointerBuffer devices = stack.mallocPointer(count.get(0));
                check(vkEnumeratePhysicalDevices(instance, count, devices), "vkEnumeratePhysicalDevices");
                VkPhysicalDevice best = null;
                int bestScore = -1, bestFamily = -1;
                for (int i = 0; i < devices.capacity(); i++) {
                    VkPhysicalDevice pd = new VkPhysicalDevice(devices.get(i), instance);
                    int family = computeFamily(pd, stack);
                    int score = deviceScore(pd, stack);
                    if (family >= 0 && score > bestScore) {
                        best = pd;
                        bestScore = score;
                        bestFamily = family;
                    }
                }
                if (best == null) {
                    throw new IllegalStateException("No Vulkan GPU with a compute queue");
                }
                queueFamily = bestFamily;
                VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
                vkGetPhysicalDeviceProperties(best, props);
                deviceName = props.deviceNameString();
                maxBufferBytes = Integer.toUnsignedLong(props.limits().maxStorageBufferRange());
                VkPhysicalDeviceFeatures supported = VkPhysicalDeviceFeatures.calloc(stack);
                vkGetPhysicalDeviceFeatures(best, supported);
                int64 = supported.shaderInt64();
                memoryProperties = VkPhysicalDeviceMemoryProperties.calloc();
                vkGetPhysicalDeviceMemoryProperties(best, memoryProperties);

                // ---- logical device
                PointerBuffer deviceExtensions = null;
                if (deviceExtensions(best, stack).contains("VK_KHR_portability_subset")) {
                    deviceExtensions = stack.pointers(stack.UTF8("VK_KHR_portability_subset"));
                }
                VkDeviceQueueCreateInfo.Buffer qci = VkDeviceQueueCreateInfo.calloc(1, stack);
                qci.get(0).sType$Default().queueFamilyIndex(queueFamily).pQueuePriorities(stack.floats(1f));
                VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(stack).sType$Default().pQueueCreateInfos(qci)
                        .ppEnabledExtensionNames(deviceExtensions)
                        .pEnabledFeatures(VkPhysicalDeviceFeatures.calloc(stack).shaderInt64(int64));
                PointerBuffer pDevice = stack.mallocPointer(1);
                check(vkCreateDevice(best, dci, null, pDevice), "vkCreateDevice");
                device = new VkDevice(pDevice.get(0), best, dci);
                PointerBuffer pQueue = stack.mallocPointer(1);
                vkGetDeviceQueue(device, queueFamily, 0, pQueue);
                queue = new VkQueue(pQueue.get(0), device);
            } catch (RuntimeException | Error e) {
                if (device != null) {
                    vkDestroyDevice(device, null);
                }
                if (memoryProperties != null) {
                    memoryProperties.free();
                }
                vkDestroyInstance(instance, null);
                throw e;
            }
        }
        System.out.println("[Loom] Vulkan compute on " + deviceName);
    }

    public String deviceName() {
        return deviceName;
    }

    /** True when shaders may use 64-bit integers. */
    public boolean hasInt64() {
        return int64;
    }

    /** Largest buffer a shader may bind. */
    public long maxBufferBytes() {
        return maxBufferBytes;
    }

    /**
     * Loads a compute pipeline from SPIR-V packaged beside {@code owner}. Every
     * binding is a storage buffer; push constants are {@code pushInts} ints.
     */
    public Kernel kernel(Class<?> owner, String spirvResource, int bindings, int pushInts) throws IOException {
        byte[] code;
        try (InputStream in = owner.getResourceAsStream(spirvResource)) {
            if (in == null) {
                throw new IOException("Missing packaged shader " + spirvResource);
            }
            code = in.readAllBytes();
        }
        return new Kernel(code, bindings, pushInts);
    }

    /** A host-visible storage buffer of {@code bytes}, mapped for its lifetime. */
    public Buffer buffer(long bytes) {
        if (bytes > maxBufferBytes) {
            throw new IllegalStateException("Buffer of " + bytes + " bytes exceeds the GPU limit of " + maxBufferBytes);
        }
        return new Buffer(Math.max(4, bytes));
    }

    /** A compute pipeline; create {@link Job}s to run it. */
    public final class Kernel implements AutoCloseable {
        private final int bindings;
        private final int pushInts;
        private long setLayout, layout, pipeline;

        private Kernel(byte[] code, int bindings, int pushInts) {
            this.bindings = bindings;
            this.pushInts = pushInts;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkDescriptorSetLayoutBinding.Buffer slots = VkDescriptorSetLayoutBinding.calloc(bindings, stack);
                for (int i = 0; i < bindings; i++) {
                    slots.get(i).binding(i).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(1)
                            .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                }
                LongBuffer handle = stack.mallocLong(1);
                check(vkCreateDescriptorSetLayout(device,
                        VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(slots), null, handle),
                        "vkCreateDescriptorSetLayout");
                setLayout = handle.get(0);
                VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                        .pSetLayouts(stack.longs(setLayout));
                if (pushInts > 0) {
                    VkPushConstantRange.Buffer push = VkPushConstantRange.calloc(1, stack);
                    push.get(0).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).size(pushInts * Integer.BYTES);
                    layoutInfo.pPushConstantRanges(push);
                }
                check(vkCreatePipelineLayout(device, layoutInfo, null, handle), "vkCreatePipelineLayout");
                layout = handle.get(0);

                ByteBuffer spirv = MemoryUtil.memAlloc(code.length).put(code).flip();
                try {
                    check(vkCreateShaderModule(device, VkShaderModuleCreateInfo.calloc(stack).sType$Default()
                            .pCode(spirv), null, handle), "vkCreateShaderModule");
                } finally {
                    MemoryUtil.memFree(spirv);
                }
                long module = handle.get(0);
                try {
                    VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                            .sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT).module(module)
                            .pName(stack.UTF8("main"));
                    VkComputePipelineCreateInfo.Buffer info = VkComputePipelineCreateInfo.calloc(1, stack);
                    info.get(0).sType$Default().stage(stage).layout(layout);
                    check(vkCreateComputePipelines(device, VK_NULL_HANDLE, info, null, handle),
                            "vkCreateComputePipelines");
                    pipeline = handle.get(0);
                } finally {
                    vkDestroyShaderModule(device, module, null);
                }
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }

        /** A job bound to {@code buffers}, one per binding in order. */
        public Job job(Buffer... buffers) {
            if (buffers.length != bindings) {
                throw new IllegalArgumentException("Kernel needs " + bindings + " buffers, got " + buffers.length);
            }
            return new Job(this, buffers);
        }

        @Override
        public void close() {
            if (pipeline != NULL) {
                vkDestroyPipeline(device, pipeline, null);
            }
            if (layout != NULL) {
                vkDestroyPipelineLayout(device, layout, null);
            }
            if (setLayout != NULL) {
                vkDestroyDescriptorSetLayout(device, setLayout, null);
            }
            pipeline = layout = setLayout = NULL;
        }
    }

    /** Host-visible, coherent storage buffer; {@link #ints()} and {@link #bytes()} view it in place. */
    public final class Buffer implements AutoCloseable {
        private final long size;
        private long buffer, memory;
        private ByteBuffer mapped;

        private Buffer(long size) {
            this.size = size;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer handle = stack.mallocLong(1);
                check(vkCreateBuffer(device, VkBufferCreateInfo.calloc(stack).sType$Default().size(size)
                        .usage(VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                        .sharingMode(VK_SHARING_MODE_EXCLUSIVE), null, handle), "vkCreateBuffer");
                buffer = handle.get(0);
                VkMemoryRequirements requirements = VkMemoryRequirements.malloc(stack);
                vkGetBufferMemoryRequirements(device, buffer, requirements);
                // Host-visible so data is written and read in place; device-local
                // too where available (unified memory, resizable BAR).
                int type = memoryType(requirements.memoryTypeBits(),
                        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
                check(vkAllocateMemory(device, VkMemoryAllocateInfo.calloc(stack).sType$Default()
                        .allocationSize(requirements.size()).memoryTypeIndex(type), null, handle),
                        "vkAllocateMemory");
                memory = handle.get(0);
                check(vkBindBufferMemory(device, buffer, memory, 0), "vkBindBufferMemory");
                PointerBuffer pData = stack.mallocPointer(1);
                check(vkMapMemory(device, memory, 0, size, 0, pData), "vkMapMemory");
                mapped = MemoryUtil.memByteBuffer(pData.get(0), (int) Math.min(size, Integer.MAX_VALUE));
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }

        public long size() {
            return size;
        }

        /** The mapped memory as native-order ints, positioned at 0. */
        public IntBuffer ints() {
            return mapped.duplicate().order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        }

        /** The mapped memory as bytes, positioned at 0. */
        public ByteBuffer bytes() {
            return mapped.duplicate();
        }

        @Override
        public void close() {
            if (buffer != NULL) {
                vkDestroyBuffer(device, buffer, null);
            }
            if (memory != NULL) {
                vkFreeMemory(device, memory, null); // also unmaps
            }
            buffer = memory = NULL;
            mapped = null;
        }
    }

    /** A kernel bound to buffers, with its own command buffer and fence; one run at a time. */
    public final class Job implements AutoCloseable {
        private final Kernel kernel;
        private final Buffer[] buffers;
        private long descriptorPool, descriptorSet, commandPool, fence;
        private VkCommandBuffer commands;

        private Job(Kernel kernel, Buffer[] buffers) {
            this.kernel = kernel;
            this.buffers = buffers.clone();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer handle = stack.mallocLong(1);
                VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(1, stack);
                sizes.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(buffers.length);
                check(vkCreateDescriptorPool(device, VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                        .maxSets(1).pPoolSizes(sizes), null, handle), "vkCreateDescriptorPool");
                descriptorPool = handle.get(0);
                check(vkAllocateDescriptorSets(device, VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                        .descriptorPool(descriptorPool).pSetLayouts(stack.longs(kernel.setLayout)), handle),
                        "vkAllocateDescriptorSets");
                descriptorSet = handle.get(0);
                VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(buffers.length, stack);
                for (int i = 0; i < buffers.length; i++) {
                    VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack);
                    info.get(0).buffer(buffers[i].buffer).offset(0).range(VK_WHOLE_SIZE);
                    writes.get(i).sType$Default().dstSet(descriptorSet).dstBinding(i).descriptorCount(1)
                            .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).pBufferInfo(info);
                }
                vkUpdateDescriptorSets(device, writes, null);

                check(vkCreateCommandPool(device, VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                        .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT).queueFamilyIndex(queueFamily), null,
                        handle), "vkCreateCommandPool");
                commandPool = handle.get(0);
                PointerBuffer pCommands = stack.mallocPointer(1);
                check(vkAllocateCommandBuffers(device, VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                        .commandPool(commandPool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1),
                        pCommands), "vkAllocateCommandBuffers");
                commands = new VkCommandBuffer(pCommands.get(0), device);
                check(vkCreateFence(device, VkFenceCreateInfo.calloc(stack).sType$Default(), null, handle),
                        "vkCreateFence");
                fence = handle.get(0);
            } catch (RuntimeException | Error e) {
                close();
                throw e;
            }
        }

        /**
         * Records commands with {@code record}, submits them and waits. Results
         * are visible in the buffers' mapped memory when this returns.
         */
        public void run(Consumer<Recorder> record) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                check(vkResetCommandBuffer(commands, 0), "vkResetCommandBuffer");
                check(vkBeginCommandBuffer(commands, VkCommandBufferBeginInfo.calloc(stack).sType$Default()
                        .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
                vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_COMPUTE, kernel.pipeline);
                vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_COMPUTE, kernel.layout, 0,
                        stack.longs(descriptorSet), null);
                record.accept(new Recorder(this));
                new Recorder(this).barrier(); // make results visible to the host
                check(vkEndCommandBuffer(commands), "vkEndCommandBuffer");
                VkSubmitInfo submit = VkSubmitInfo.calloc(stack).sType$Default()
                        .pCommandBuffers(stack.pointers(commands));
                synchronized (queueLock) {
                    check(vkQueueSubmit(queue, submit, fence), "vkQueueSubmit");
                }
                check(vkWaitForFences(device, stack.longs(fence), true, Long.MAX_VALUE), "vkWaitForFences");
                check(vkResetFences(device, stack.longs(fence)), "vkResetFences");
            }
        }

        /** Releases the job's command and descriptor objects; buffers belong to the caller. */
        @Override
        public void close() {
            if (fence != NULL) {
                vkDestroyFence(device, fence, null);
            }
            if (commandPool != NULL) {
                vkDestroyCommandPool(device, commandPool, null);
            }
            if (descriptorPool != NULL) {
                vkDestroyDescriptorPool(device, descriptorPool, null);
            }
            fence = commandPool = descriptorPool = NULL;
        }
    }

    /** Commands recorded into a {@link Job}; the kernel and its buffers are already bound. */
    public final class Recorder {
        private final Job job;

        private Recorder(Job job) {
            this.job = job;
        }

        /** Fills the first {@code bytes} of binding {@code binding} with {@code value}. */
        public Recorder fill(int binding, long bytes, int value) {
            vkCmdFillBuffer(job.commands, job.buffers[binding].buffer, 0, bytes, value);
            return this;
        }

        public Recorder push(int... values) {
            if (values.length != job.kernel.pushInts) {
                throw new IllegalArgumentException("Kernel takes " + job.kernel.pushInts + " push constants");
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdPushConstants(job.commands, job.kernel.layout, VK_SHADER_STAGE_COMPUTE_BIT, 0,
                        stack.ints(values));
            }
            return this;
        }

        public Recorder dispatch(int groupsX, int groupsY, int groupsZ) {
            vkCmdDispatch(job.commands, groupsX, groupsY, groupsZ);
            return this;
        }

        /** Orders all earlier fills and dispatches before anything later, including host reads. */
        public Recorder barrier() {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
                barrier.get(0).sType$Default()
                        .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT
                                | VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_HOST_READ_BIT);
                vkCmdPipelineBarrier(job.commands,
                        VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT
                                | VK_PIPELINE_STAGE_HOST_BIT,
                        0, barrier, null, null);
            }
            return this;
        }
    }

    /** Workgroups needed to cover {@code size} items at {@code localSize} per group. */
    public static int groups(long size, int localSize) {
        return (int) ((size + localSize - 1) / localSize);
    }

    private int memoryType(int typeBits, int required, int preferred) {
        int fallback = -1;
        for (int i = 0; i < memoryProperties.memoryTypeCount(); i++) {
            if ((typeBits & (1 << i)) == 0) {
                continue;
            }
            int flags = memoryProperties.memoryTypes(i).propertyFlags();
            if ((flags & required) != required) {
                continue;
            }
            if ((flags & preferred) == preferred) {
                return i;
            }
            if (fallback < 0) {
                fallback = i;
            }
        }
        if (fallback < 0) {
            throw new IllegalStateException("No host-visible GPU memory");
        }
        return fallback;
    }

    private static int deviceScore(VkPhysicalDevice pd, MemoryStack stack) {
        try (MemoryStack frame = stack.push()) {
            VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(frame);
            vkGetPhysicalDeviceProperties(pd, props);
            return switch (props.deviceType()) {
            case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> 3;
            case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> 2;
            case VK_PHYSICAL_DEVICE_TYPE_CPU -> -1;
            default -> 1;
            };
        }
    }

    private static int computeFamily(VkPhysicalDevice pd, MemoryStack stack) {
        try (MemoryStack frame = stack.push()) {
            IntBuffer count = frame.mallocInt(1);
            vkGetPhysicalDeviceQueueFamilyProperties(pd, count, null);
            VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.malloc(count.get(0), frame);
            vkGetPhysicalDeviceQueueFamilyProperties(pd, count, families);
            for (int i = 0; i < families.capacity(); i++) {
                if ((families.get(i).queueFlags() & VK_QUEUE_COMPUTE_BIT) != 0) {
                    return i;
                }
            }
            return -1;
        }
    }

    private static Set<String> instanceExtensions(MemoryStack stack) {
        try (MemoryStack frame = stack.push()) {
            IntBuffer count = frame.mallocInt(1);
            check(vkEnumerateInstanceExtensionProperties((ByteBuffer) null, count, null),
                    "vkEnumerateInstanceExtensionProperties");
            VkExtensionProperties.Buffer props = VkExtensionProperties.malloc(count.get(0), frame);
            check(vkEnumerateInstanceExtensionProperties((ByteBuffer) null, count, props),
                    "vkEnumerateInstanceExtensionProperties");
            Set<String> names = new HashSet<>();
            props.forEach(p -> names.add(p.extensionNameString()));
            return names;
        }
    }

    private static Set<String> deviceExtensions(VkPhysicalDevice pd, MemoryStack stack) {
        try (MemoryStack frame = stack.push()) {
            IntBuffer count = frame.mallocInt(1);
            check(vkEnumerateDeviceExtensionProperties(pd, (ByteBuffer) null, count, null),
                    "vkEnumerateDeviceExtensionProperties");
            VkExtensionProperties.Buffer props = VkExtensionProperties.malloc(count.get(0), frame);
            check(vkEnumerateDeviceExtensionProperties(pd, (ByteBuffer) null, count, props),
                    "vkEnumerateDeviceExtensionProperties");
            Set<String> names = new HashSet<>();
            props.forEach(p -> names.add(p.extensionNameString()));
            return names;
        }
    }

    private static void check(int result, String what) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(what + " failed: VkResult " + result);
        }
    }
}
