package com.neoloom.gui.gif;

import java.awt.AWTEvent;
import java.awt.Color;
import java.awt.Component;
import java.awt.GraphicsConfiguration;
import java.awt.Graphics2D;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.swing.JComponent;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import com.jinteractive.main.GraphicsPanel;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;

/**
 * Records part of the Neu window as an animated GIF: pick a region, record,
 * then trim and export in {@link GifEditorDisplay}.
 * <p>
 * Frames are painted from Neu's own window, the way {@code WindowSnipper}
 * works, so no screen-recording permission is needed and nothing outside Neu
 * is captured. The pointer is not part of a painted frame, so its position is
 * sampled alongside each one and drawn back in at export.
 */
public final class GifRecorder {
	static final int TARGET_FPS = 20;
	private static final long FRAME_NANOS = 1_000_000_000L / TARGET_FPS;
	private static final long MAX_DURATION_MS = 10 * 60_000L;
	/** Frames bigger than this are captured below display resolution; GIFs this large are rare anyway. */
	private static final int MAX_CAPTURE_PIXELS = 2560 * 1600;
	/** Capture skips frames while this much raw pixel data waits to be compressed. */
	private static final long MAX_QUEUED_BYTES = 192L << 20;
	private static final float CLICK_FADE_MS = 280f;

	// Swing thread only.
	private static GifRecorder active;
	private static boolean selecting;
	private static Rectangle lastRegion;

	/** The thread currently painting a frame, so overlays can leave themselves out. */
	private static volatile Thread paintingThread;

	/** Where GIFs are saved unless the user picks somewhere else. */
	public static File defaultFolder() {
		return new File(NeuFiles.data(), "gifs");
	}

	/** Spotlight entry point: choose a region and record it, or stop the recording in progress. */
	public static void toggle(GraphicsPanel panel) {
		SwingUtilities.invokeLater(() -> {
			if (active != null) {
				active.stop();
				return;
			}
			if (selecting || GifEditorDisplay.isOpen()) {
				return;
			}
			selecting = true;
			GifRegionSelector.begin(panel, lastRegion, region -> {
				selecting = false;
				lastRegion = region;
				JRootPane root = SwingUtilities.getRootPane(panel);
				if (root != null) {
					active = new GifRecorder(panel, root, region);
				}
			}, () -> selecting = false);
		});
	}

	/** True while a frame is being painted for the GIF on the calling thread. */
	static boolean isPaintingFrame() {
		return paintingThread == Thread.currentThread();
	}

	static double displayScale(Component component) {
		GraphicsConfiguration config = component.getGraphicsConfiguration();
		double scale = config == null ? 1 : config.getDefaultTransform().getScaleX();
		return scale > 0 ? scale : 1;
	}

	/** The pixel size a region is captured at: display resolution, capped for very large regions. */
	static Rectangle capturePixels(Rectangle region, double displayScale) {
		double scale = displayScale;
		double pixels = region.width * scale * region.height * scale;
		if (pixels > MAX_CAPTURE_PIXELS) {
			scale *= Math.sqrt(MAX_CAPTURE_PIXELS / pixels);
		}
		return new Rectangle(0, 0, Math.max(1, (int) Math.round(region.width * scale)),
				Math.max(1, (int) Math.round(region.height * scale)));
	}

	/** Paints {@code region} of the window (layered pane points) into a new image of the given size. */
	static BufferedImage paintRegion(JRootPane root, Rectangle region, int width, int height) {
		return paintRegion(root, region, new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB));
	}

	/** Paints {@code region} of the window (layered pane points) over all of {@code image}. Swing thread only. */
	static BufferedImage paintRegion(JRootPane root, Rectangle region, BufferedImage image) {
		JComponent content = root.getLayeredPane();
		int width = image.getWidth();
		int height = image.getHeight();
		Graphics2D g = image.createGraphics();
		paintingThread = Thread.currentThread();
		try {
			g.setColor(content.getBackground() == null ? Color.BLACK : content.getBackground());
			g.fillRect(0, 0, width, height);
			g.scale(width / (double) region.width, height / (double) region.height);
			g.translate(-region.x, -region.y);
			g.clipRect(region.x, region.y, region.width, region.height);
			content.paint(g);
		} finally {
			paintingThread = null;
			g.dispose();
		}
		return image;
	}

	// ------------------------------------------------------------ a session

	private final GraphicsPanel panel;
	private final JRootPane root;
	private final Rectangle region;
	private final int width;
	private final int height;
	private final double scale;
	private final long memoryLimit;
	private final GifFrameStore store;
	/** Diffs frames in capture order; the only thread that touches {@link #samples}. */
	private final ExecutorService worker;
	private final List<GifRecording.Sample> samples = new ArrayList<>();
	/** Frame buffers handed back by the worker, so capture doesn't allocate a full frame every tick. */
	private final Queue<BufferedImage> spareFrames = new ConcurrentLinkedQueue<>();
	private final GifRecordingOverlay overlay;
	private final Timer timer;
	private final AWTEventListener mouseListener;
	private final long startNanos;

	private volatile boolean paused;
	private volatile long pausedNanos;
	private volatile long pauseStartedNanos;
	private volatile boolean mouseDown;
	private volatile long releasedNanos;
	private long nextCaptureNanos;
	private boolean stopping;

	private GifRecorder(GraphicsPanel panel, JRootPane root, Rectangle region) {
		this.panel = panel;
		this.root = root;
		this.region = new Rectangle(region);
		Rectangle pixels = capturePixels(region, displayScale(root));
		this.width = pixels.width;
		this.height = pixels.height;
		this.scale = width / (double) region.width;
		this.memoryLimit = Math.min(2L << 30, Runtime.getRuntime().maxMemory() / 3);
		this.store = new GifFrameStore(width, height);
		this.worker = Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "gif-capture");
			thread.setDaemon(true);
			return thread;
		});
		this.overlay = new GifRecordingOverlay(panel, this, root.getLayeredPane(), region);
		this.mouseListener = event -> {
			int id = event.getID();
			if (id == MouseEvent.MOUSE_PRESSED) {
				mouseDown = true;
			} else if (id == MouseEvent.MOUSE_RELEASED) {
				mouseDown = false;
				releasedNanos = System.nanoTime();
			}
		};
		Toolkit.getDefaultToolkit().addAWTEventListener(mouseListener, AWTEvent.MOUSE_EVENT_MASK);
		this.startNanos = System.nanoTime();
		this.releasedNanos = startNanos - TimeUnit.HOURS.toNanos(1);
		this.nextCaptureNanos = startNanos;
		// Ticks often and lets the capture schedule decide, so frames land close to on time.
		this.timer = new Timer(10, event -> tick());
		this.timer.setCoalesce(true);
		this.timer.start();
	}

	boolean isPaused() {
		return paused;
	}

	/** Recording time so far, not counting pauses. */
	long elapsedMs() {
		long now = paused ? pauseStartedNanos : System.nanoTime();
		return Math.max(0, (now - startNanos - pausedNanos) / 1_000_000L);
	}

	private void tick() {
		if (stopping || paused) {
			return;
		}
		long now = System.nanoTime();
		if (now < nextCaptureNanos) {
			return;
		}
		long elapsed = elapsedMs();
		if (elapsed >= MAX_DURATION_MS) {
			stop("Recording stopped at the 10 minute limit.");
			return;
		}
		if (store.storedBytes() >= memoryLimit) {
			stop("Recording stopped early: it reached the memory set aside for it.");
			return;
		}
		if (store.queuedBytes() > MAX_QUEUED_BYTES || !root.isShowing()) {
			nextCaptureNanos = now + FRAME_NANOS;
			return;
		}

		BufferedImage image = spareFrames.poll();
		if (image == null) {
			image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		}
		paintRegion(root, region, image);
		long cost = System.nanoTime() - now;
		// Painting runs on the Swing thread; keep it to about a third of that thread's time.
		nextCaptureNanos = Math.max(nextCaptureNanos + FRAME_NANOS, now + Math.max(FRAME_NANOS * 3 / 4, cost * 3));

		boolean inside = false;
		float cursorX = 0;
		float cursorY = 0;
		PointerInfo pointer = MouseInfo.getPointerInfo();
		if (pointer != null) {
			Point p = pointer.getLocation();
			SwingUtilities.convertPointFromScreen(p, root.getLayeredPane());
			inside = region.contains(p);
			cursorX = (float) ((p.x - region.x) * scale);
			cursorY = (float) ((p.y - region.y) * scale);
		}
		float click = mouseDown ? 1f : Math.max(0f, 1f - (now - releasedNanos) / 1e6f / CLICK_FADE_MS);

		BufferedImage frame = image;
		int[] pixels = ((DataBufferInt) frame.getRaster().getDataBuffer()).getData();
		// The image index is known once the worker has compared the frame with the last one.
		GifRecording.Sample sample = new GifRecording.Sample(elapsed, -1, cursorX, cursorY, inside, click);
		worker.execute(() -> {
			samples.add(sample.withImage(store.add(pixels)));
			if (spareFrames.size() < 3) {
				spareFrames.offer(frame);
			}
		});
	}

	void togglePause() {
		if (stopping) {
			return;
		}
		if (paused) {
			pausedNanos += System.nanoTime() - pauseStartedNanos;
			paused = false;
			nextCaptureNanos = System.nanoTime();
		} else {
			pauseStartedNanos = System.nanoTime();
			paused = true;
		}
	}

	/** Stops and opens the editor once the last frames are stored. */
	void stop() {
		stop(null);
	}

	private void stop(String notice) {
		if (stopping) {
			return;
		}
		long durationMs = elapsedMs();
		stopping = true;
		timer.stop();
		Toolkit.getDefaultToolkit().removeAWTEventListener(mouseListener);
		overlay.finishing();
		worker.shutdown();
		Thread finisher = new Thread(() -> {
			GifRecording recording = null;
			String problem = null;
			try {
				worker.awaitTermination(2, TimeUnit.MINUTES);
				store.finish();
				if (!samples.isEmpty()) {
					long lastSample = samples.get(samples.size() - 1).timeMs();
					recording = new GifRecording(store, samples, Math.max(durationMs, lastSample + 1000 / TARGET_FPS),
							scale);
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				problem = "The recording was interrupted.";
			} catch (RuntimeException e) {
				problem = "Could not finish the recording: " + e.getMessage();
			}
			GifRecording result = recording;
			String message = problem;
			SwingUtilities.invokeLater(() -> {
				overlay.destroy();
				active = null;
				if (result == null) {
					store.discard();
					report(panel, message != null ? message : "Nothing was recorded.");
				} else {
					try {
						GifEditorDisplay.open(panel, result, notice);
					} catch (RuntimeException e) {
						result.dispose();
						report(panel, "Could not open the GIF editor: " + e.getMessage());
					}
				}
			});
		}, "gif-finish");
		finisher.setDaemon(true);
		finisher.start();
	}

	private static void report(GraphicsPanel panel, String message) {
		if (panel instanceof Neu neu) {
			neu.alert(message);
		} else {
			System.err.println(message);
		}
	}

	/** Throws the recording away. */
	void cancel() {
		if (stopping) {
			return;
		}
		stopping = true;
		timer.stop();
		Toolkit.getDefaultToolkit().removeAWTEventListener(mouseListener);
		overlay.destroy();
		active = null;
		worker.shutdownNow();
		Thread cleaner = new Thread(() -> {
			try {
				worker.awaitTermination(1, TimeUnit.MINUTES);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			store.discard();
		}, "gif-discard");
		cleaner.setDaemon(true);
		cleaner.start();
	}
}
