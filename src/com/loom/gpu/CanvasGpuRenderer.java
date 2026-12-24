package com.loom.gpu;

import static org.lwjgl.opengl.GL11.GL_RENDERER;
import static org.lwjgl.opengl.GL11.GL_VERSION;
import static org.lwjgl.opengl.GL11.glGetString;

import java.awt.image.BufferedImage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;


import com.loom.GLContextManager;

/**
 * Runs a UiCanvas script's GPU hooks on one dedicated OpenGL thread and hands
 * finished frames to the UI thread. {@link #frame} is called from the canvas's
 * draw: it starts a frame and waits briefly for it, so script state is normally
 * touched by one thread at a time; a frame that takes longer is shown when it
 * is ready while the previous one stays on screen.
 */
public final class CanvasGpuRenderer implements AutoCloseable {
	/** A script callback that receives the Gpu. */
	@FunctionalInterface
	public interface Hook {
		void call(Gpu gpu) throws Throwable;
	}

	private final Hook setup, render;
	private final Consumer<String> warnings;
	private final ExecutorService worker;
	private final BufferedImage[] images = new BufferedImage[2];
	private int nextImage;
	private Future<BufferedImage> pending;
	private BufferedImage lastFrame;
	private volatile Throwable failure;
	private volatile boolean closed;
	private volatile String backend = "";

	// Worker thread only.
	private Gpu gpu;
	private long startNanos, lastNanos;

	/**
	 * @param setup    called once on the GPU thread before the first render (may be null)
	 * @param render   called every frame on the GPU thread (may be null)
	 * @param warnings receives non-fatal problems such as OpenGL errors
	 */
	public CanvasGpuRenderer(Hook setup, Hook render, Consumer<String> warnings) {
		this.setup = setup;
		this.render = render;
		this.warnings = warnings == null ? w -> {
		} : warnings;
		worker = Executors.newSingleThreadExecutor(r -> {
			Thread thread = new Thread(r, "UiCanvas-OpenGL");
			thread.setDaemon(true);
			return thread;
		});
	}

	/**
	 * Renders a frame of width × height canvas pixels and returns the newest
	 * finished frame (null until the first one is ready, or after a setup
	 * failure). Rethrows an error from this frame's render hook.
	 */
	public synchronized BufferedImage frame(int width, int height, float mouseX, float mouseY, boolean mousePressed,
			long waitMillis) throws Throwable {
		if (closed || failure != null)
			return lastFrame;
		if (pending == null) {
			BufferedImage target = images[nextImage];
			pending = worker.submit(() -> renderOnWorker(width, height, mouseX, mouseY, mousePressed, target));
		}
		try {
			BufferedImage image = pending.get(waitMillis, TimeUnit.MILLISECONDS);
			pending = null;
			images[nextImage] = image;
			nextImage = 1 - nextImage;
			lastFrame = image;
		} catch (TimeoutException stillRendering) {
			// Keep showing the previous frame; collect this one next time.
		} catch (ExecutionException e) {
			pending = null;
			throw e.getCause() == null ? e : e.getCause();
		}
		return lastFrame;
	}

	private BufferedImage renderOnWorker(int width, int height, float mouseX, float mouseY, boolean pressed,
			BufferedImage target) throws Exception {
		if (closed)
			return lastFrame;
		try {
			GLContextManager.ensureContext();
		} catch (RuntimeException e) {
			failure = e;
			throw e;
		}
		long now = System.nanoTime();
		if (gpu == null) {
			backend = glGetString(GL_RENDERER) + " / OpenGL " + glGetString(GL_VERSION);
			gpu = new Gpu(width, height);
			startNanos = lastNanos = now;
			gpu.beginFrame(width, height, 0, 0, mouseX, mouseY, pressed);
			if (setup != null) {
				try {
					call(setup);
				} catch (Exception | Error t) {
					failure = t;
					throw t;
				}
			}
			report(gpu.drainErrors(), "setup");
		}
		float time = (now - startNanos) / 1e9f;
		float delta = (now - lastNanos) / 1e9f;
		lastNanos = now;
		gpu.beginFrame(width, height, time, delta, mouseX, mouseY, pressed);
		try {
			if (render != null)
				call(render);
		} finally {
			gpu.endFrame();
			report(gpu.drainErrors(), "render");
		}
		BufferedImage image = gpu.readScreen(target);
		report(gpu.drainErrors(), "readback");
		return image;
	}

	private void call(Hook hook) throws Exception {
		try {
			hook.call(gpu);
		} catch (Exception | Error e) {
			throw e;
		} catch (Throwable t) {
			throw new RuntimeException(t);
		}
	}

	private void report(String error, String phase) {
		if (error != null)
			warnings.accept(error + " during " + phase);
	}

	/** The error that stopped GPU rendering (setup failed, or OpenGL 4.0 is missing), or null. */
	public Throwable getFailure() {
		return failure;
	}

	/** GPU and OpenGL version once rendering has started. */
	public String getBackend() {
		return backend;
	}

	@Override
	public void close() {
		if (closed)
			return;
		closed = true;
		try {
			worker.submit(() -> {
				try {
					if (gpu != null)
						gpu.dispose();
				} catch (Throwable ignored) {
					// The context is going away regardless.
				} finally {
					gpu = null;
					GLContextManager.cleanupThread();
				}
			});
		} catch (RuntimeException ignored) {
			// Already shut down.
		}
		worker.shutdown();
	}
}
