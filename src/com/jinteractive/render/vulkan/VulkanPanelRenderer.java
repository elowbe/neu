package com.jinteractive.render.vulkan;

import java.awt.Canvas;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.dnd.DropTarget;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.lang.reflect.InvocationTargetException;
import java.util.function.Consumer;

import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;

import org.lwjgl.system.JNI;
import org.lwjgl.system.macosx.ObjCRuntime;

/**
 * Puts a Vulkan surface behind a Swing component.
 * <p>
 * A heavyweight {@link Canvas} fills the component and presents the frames;
 * its mouse events are re-dispatched to the component, so listeners registered
 * on the component keep working unchanged. Painting code is run on the event
 * dispatch thread (where Swing ran it before) against a
 * {@link VulkanGraphics2D}; GPU submission happens on the caller's thread.
 */
public final class VulkanPanelRenderer {

	/** System property / environment switch: {@code vulkan} (default) or {@code java2d}. */
	public static final String RENDERER_PROPERTY = "jinteractive.renderer";

	/** True unless the user asked for Java2D. */
	public static boolean isRequested() {
		String v = System.getProperty(RENDERER_PROPERTY);
		if (v == null) {
			v = System.getenv("JINTERACTIVE_RENDERER");
		}
		return v == null || !v.trim().equalsIgnoreCase("java2d");
	}

	/**
	 * Attaches a Vulkan surface to {@code host}, or returns null if Vulkan is
	 * disabled or unavailable (the caller keeps using Java2D).
	 */
	public static VulkanPanelRenderer attach(JComponent host) {
		if (!isRequested()) {
			return null;
		}
		try {
			VulkanContext ctx = VulkanContext.get();
			return new VulkanPanelRenderer(ctx, host);
		} catch (Throwable t) {
			System.err.println("[JInteractive] Vulkan unavailable, using Java2D: " + rootMessage(t));
			return null;
		}
	}

	private static String rootMessage(Throwable t) {
		Throwable r = t;
		while (r.getCause() != null && r.getCause() != r) {
			r = r.getCause();
		}
		return r == t ? String.valueOf(t) : t.getMessage() + " (" + r + ")";
	}

	private final JComponent host;
	private final SurfaceCanvas canvas;
	private final VulkanRenderer renderer;
	private final FrameRecorder recorder;
	private volatile boolean failed;
	private volatile boolean disposed;
	private volatile boolean hidden;
	private int consecutiveErrors;
	private long presentedFrames;
	// ---- last frame statistics
	private volatile long recordNanos, submitNanos;
	private volatile int drawCommands, vertices;

	/** The heavyweight canvas the frames are presented on. */
	private final class SurfaceCanvas extends Canvas {
		private static final long serialVersionUID = 1L;

		SurfaceCanvas() {
			setFocusable(false);
			setIgnoreRepaint(true);
			setBackground(Color.black);
		}

		@Override
		public void paint(Graphics g) {
			// Frames are presented by the render loop.
		}

		@Override
		public void update(Graphics g) {
		}

		@Override
		public void removeNotify() {
			// The native window is about to go away: drop the surface first.
			try {
				renderer.destroySurface(this);
			} catch (Throwable t) {
				t.printStackTrace();
			}
			super.removeNotify();
		}
	}

	private VulkanPanelRenderer(VulkanContext ctx, JComponent host) {
		this.host = host;
		this.renderer = new VulkanRenderer(ctx);
		this.recorder = new FrameRecorder(renderer.maxTextureDimension());
		this.canvas = new SurfaceCanvas();
		forwardEvents();
		// Lightweight popups would sit under the native surface.
		JPopupMenu.setDefaultLightWeightPopupEnabled(false);
		ToolTipManager.sharedInstance().setLightWeightPopupEnabled(false);
		host.add(canvas);
		canvas.setBounds(0, 0, Math.max(1, host.getWidth()), Math.max(1, host.getHeight()));
	}

	private void forwardEvents() {
		MouseAdapterForward f = new MouseAdapterForward();
		canvas.addMouseListener(f);
		canvas.addMouseMotionListener(f);
		canvas.addMouseWheelListener(f);
	}

	/** Re-dispatches canvas mouse events to the host with host-relative coordinates. */
	private final class MouseAdapterForward implements MouseListener, MouseMotionListener, MouseWheelListener {
		private void forward(MouseEvent e) {
			MouseEvent converted = SwingUtilities.convertMouseEvent(canvas, e, host);
			host.dispatchEvent(converted);
			if (converted.isConsumed()) {
				e.consume();
			}
		}

		@Override
		public void mouseClicked(MouseEvent e) {
			forward(e);
		}

		@Override
		public void mousePressed(MouseEvent e) {
			if (host.isFocusable() && !host.hasFocus()) {
				host.requestFocusInWindow();
			}
			forward(e);
		}

		@Override
		public void mouseReleased(MouseEvent e) {
			forward(e);
		}

		@Override
		public void mouseEntered(MouseEvent e) {
			forward(e);
		}

		@Override
		public void mouseExited(MouseEvent e) {
			forward(e);
		}

		@Override
		public void mouseDragged(MouseEvent e) {
			forward(e);
		}

		@Override
		public void mouseMoved(MouseEvent e) {
			forward(e);
		}

		@Override
		public void mouseWheelMoved(MouseWheelEvent e) {
			forward(e);
		}
	}

	/** The canvas presenting frames (a child of the host). */
	public Canvas getCanvas() {
		return canvas;
	}

	/** False once Vulkan failed for this component; the host should go back to Java2D. */
	public boolean isUsable() {
		return !failed && !disposed;
	}

	/** Number of frames actually presented. */
	public long getPresentedFrames() {
		return presentedFrames;
	}

	/** Milliseconds the last frame spent running paint code (on the event thread). */
	public double getRecordMillis() {
		return recordNanos / 1e6;
	}

	/**
	 * Milliseconds the last frame spent in GPU submission and presentation
	 * (includes waiting for vsync when it is enabled).
	 */
	public double getSubmitMillis() {
		return submitNanos / 1e6;
	}

	/** Batched draw commands in the last frame. */
	public int getDrawCommands() {
		return drawCommands;
	}

	/** Vertices in the last frame. */
	public int getVertexCount() {
		return vertices;
	}

	/** Keeps the canvas covering the host. Call from the host's doLayout. */
	public void layout() {
		int w = host.getWidth(), h = host.getHeight();
		if (canvas.getX() != 0 || canvas.getY() != 0 || canvas.getWidth() != w || canvas.getHeight() != h) {
			canvas.setBounds(0, 0, Math.max(1, w), Math.max(1, h));
		}
	}

	/** Mirrors the host cursor onto the canvas (the canvas is what the pointer is over). */
	public void setCursor(Cursor c) {
		if (canvas.getCursor() != c) {
			canvas.setCursor(c);
		}
	}

	/** Mirrors a drop target set on the host onto the canvas. */
	public void setDropTarget(DropTarget hostTarget) {
		if (hostTarget == null) {
			canvas.setDropTarget(null);
			return;
		}
		new DropTarget(canvas, hostTarget.getDefaultActions(), hostTarget, true);
	}

	/**
	 * Temporarily hides the native surface so Swing content painted over the
	 * host (a visible glass pane) can be seen. While hidden the host paints
	 * with Java2D.
	 */
	public void setSurfaceHidden(boolean hide) {
		if (hide == hidden) {
			return;
		}
		hidden = hide;
		SwingUtilities.invokeLater(() -> canvas.setVisible(!hide));
		long layer = metalLayer();
		if (layer != 0) {
			JNI.invokePPPV(layer, ObjCRuntime.sel_getUid("setHidden:"), hide ? 1L : 0L,
					ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend"));
		}
	}

	public boolean isSurfaceHidden() {
		return hidden;
	}

	private long metalLayer() {
		return renderer.metalLayerHandle();
	}

	/**
	 * Records a frame by running {@code painter} on the event dispatch thread,
	 * then submits and presents it on the calling thread.
	 *
	 * @return true if a frame was presented
	 */
	public boolean renderFrame(Consumer<Graphics2D> painter) {
		if (!isUsable()) {
			return false;
		}
		final boolean[] recorded = { false };
		Runnable record = () -> {
			long t0 = System.nanoTime();
			try {
				recorded[0] = record(painter);
			} catch (Throwable t) {
				handleError(t);
			}
			recordNanos = System.nanoTime() - t0;
		};
		try {
			if (SwingUtilities.isEventDispatchThread()) {
				record.run();
			} else {
				SwingUtilities.invokeAndWait(record);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		} catch (InvocationTargetException e) {
			handleError(e.getCause());
			return false;
		}
		if (!recorded[0] || !isUsable()) {
			return false;
		}
		try {
			drawCommands = recorder.dl.cmdCount;
			vertices = recorder.dl.vertexCount;
			long t0 = System.nanoTime();
			boolean presented = renderer.render(recorder.dl);
			submitNanos = System.nanoTime() - t0;
			if (presented) {
				presentedFrames++;
			}
			consecutiveErrors = 0;
			return presented;
		} catch (Throwable t) {
			handleError(t);
			return false;
		}
	}

	private boolean record(Consumer<Graphics2D> painter) {
		int w = host.getWidth(), h = host.getHeight();
		if (w <= 0 || h <= 0 || hidden) {
			return false;
		}
		GraphicsConfiguration gc = canvas.getGraphicsConfiguration();
		if (gc == null) {
			gc = host.getGraphicsConfiguration();
		}
		double scale = gc != null ? gc.getDefaultTransform().getScaleX() : 1;
		if (scale <= 0) {
			scale = 1;
		}
		layout();
		if (canvas.isDisplayable() && canvas.isShowing()) {
			renderer.ensureSurface(canvas, scale);
		}
		int fbW = (int) Math.round(w * scale), fbH = (int) Math.round(h * scale);
		Font font = host.getFont();
		VulkanGraphics2D g = recorder.begin(fbW, fbH, scale, w, h, host.getBackground(), host.getForeground(), font,
				gc);
		try {
			painter.accept(g);
		} finally {
			recorder.end();
		}
		return true;
	}

	private void handleError(Throwable t) {
		consecutiveErrors++;
		System.err.println("[JInteractive] Vulkan frame failed: " + t);
		t.printStackTrace();
		if (consecutiveErrors >= 3) {
			failed = true;
			System.err.println("[JInteractive] Disabling Vulkan renderer after repeated failures; using Java2D.");
		}
	}

	/** Removes the canvas and releases GPU resources. */
	public void dispose() {
		if (disposed) {
			return;
		}
		disposed = true;
		Runnable r = () -> {
			try {
				host.remove(canvas);
				host.revalidate();
				host.repaint();
				renderer.dispose(canvas);
				recorder.dl.free();
			} catch (Throwable t) {
				t.printStackTrace();
			}
		};
		if (SwingUtilities.isEventDispatchThread()) {
			r.run();
		} else {
			SwingUtilities.invokeLater(r);
		}
	}

	/**
	 * Reads back the next presented frame (framebuffer pixels, so 2x on Retina).
	 * The callback runs on the render loop thread.
	 */
	public void captureNextFrame(Consumer<java.awt.image.BufferedImage> callback) {
		renderer.requestCapture(callback);
	}

	/**
	 * Diagnostic: where the native layer sits in the window (top-left based,
	 * points) next to where Swing placed the canvas. Null off macOS.
	 */
	public String describeLayerPlacement() {
		double[] f = VulkanSurfaces.layerFrameInWindow(renderer.metalLayerHandle());
		if (f == null) {
			return null;
		}
		java.awt.Point p = SwingUtilities.convertPoint(canvas, new java.awt.Point(), SwingUtilities.getRootPane(canvas));
		return String.format("layer=(%.0f,%.0f %.0fx%.0f) canvas=(%d,%d %dx%d)", f[0], f[1], f[2], f[3], p.x, p.y,
				canvas.getWidth(), canvas.getHeight());
	}

	/** Name of the GPU in use. */
	public String getDeviceName() {
		try {
			return VulkanContext.get().deviceName;
		} catch (Throwable t) {
			return "unknown";
		}
	}
}
