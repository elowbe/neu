package com.jinteractive.main;

import java.awt.AWTException;
import java.awt.Cursor;
import java.awt.GraphicsEnvironment;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.math.Vector2D;

/**
 * Pointer capture for one {@link GraphicsPanel}, like the browser Pointer Lock
 * API: while a display holds the lock the cursor is hidden, the reported mouse
 * position stays on that display (so hover, clicks and the wheel keep going to
 * it), and movement is delivered as relative deltas through
 * {@link #takeDelta(Display)}, with no screen edge to stop it.
 *
 * <p>
 * Where available, a native relative input stream keeps the physical pointer
 * fixed and accumulates fractional motion until the game consumes it.
 * Otherwise the pointer is recentered inside the visible part of the owner.
 * Both mouse events and the frame loop sample the live screen position. This
 * keeps capture working when an exit is the last event AWT sends and prevents
 * stale queued events from counting a recenter as user movement.
 *
 * <p>
 * The lock ends when the owner asks, when Escape is pressed, when the window
 * loses focus, or when the owner is destroyed, hidden or loses keyboard focus;
 * {@link GraphicsPanel#tick(float)} checks this every frame.
 */
public final class PointerLock {
	private static final int MAX_FAILED_WARPS = 3;
	/**
	 * How long the window may be unfocused or off screen before the lock ends: switching to full screen
	 * re-creates the native window, which should not drop a capture the user is in the middle of.
	 */
	private static final long FOCUS_GRACE_NANOS = 400_000_000L;
	private long windowLostSinceNanos;
	private static volatile Cursor[] blankCursors;
	private static volatile int blankPhase;

	private final GraphicsPanel panel;
	private final Object stateLock = new Object();
	private volatile Display owner;
	private final PointerDevice pointer;
	private final BooleanSupplier focused;
	private final AtomicBoolean checkQueued = new AtomicBoolean();
	/** Screen coordinates, including the effect of our own moves. */
	private Point last;
	private Point lastTarget;
	private int failedWarps;
	private double pendingDX, pendingDY;
	private volatile RelativeMotion motion;

	PointerLock(GraphicsPanel panel) {
		this(panel, new DesktopPointer(), () -> {
			java.awt.Window window = SwingUtilities.getWindowAncestor(panel);
			return panel.isShowing() && window != null && window.isFocused();
		});
	}

	PointerLock(GraphicsPanel panel, PointerDevice pointer, BooleanSupplier focused) {
		this.panel = panel;
		this.pointer = pointer;
		this.focused = focused;
		// A background or disposed window may stop ticking. Restore the cursor immediately.
		panel.addFocusListener(new FocusAdapter() {
			@Override public void focusLost(FocusEvent event) {
				suspend();
			}
		});
		panel.addHierarchyListener(event -> {
			if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !panel.isShowing()) {
				suspend();
			}
		});
	}

	/** A fully transparent cursor, for displays that hide the pointer. */
	public static Cursor blankCursor() {
		Cursor[] cursors = blankCursors();
		return cursors[blankPhase & 1];
	}

	/** Whether the cursor is one of the transparent cursors from {@link #blankCursor()}. */
	public static boolean isBlankCursor(Cursor cursor) {
		if (cursor == null) {
			return false;
		}
		Cursor[] cursors = blankCursors();
		return cursors[0] != cursors[1] && (cursor == cursors[0] || cursor == cursors[1]);
	}

	/**
	 * Switches {@link #blankCursor()} to the other transparent cursor and returns it. AWT only pushes a
	 * cursor to the OS when it differs from the last one it pushed (macOS compares by identity), so a
	 * hidden cursor that the OS put back on its own (macOS does this on key presses) could never be
	 * hidden again with the same object. Setting the other, identical-looking instance always goes
	 * through.
	 */
	static Cursor nextBlankCursor() {
		blankPhase++;
		return blankCursor();
	}

	private static Cursor[] blankCursors() {
		Cursor[] cursors = blankCursors;
		if (cursors == null) {
			synchronized (PointerLock.class) {
				cursors = blankCursors;
				if (cursors == null) {
					cursors = new Cursor[] { createBlankCursor("jinteractive-blank"), createBlankCursor("jinteractive-blank-alt") };
					blankCursors = cursors;
				}
			}
		}
		return cursors;
	}

	private static Cursor createBlankCursor(String name) {
		try {
			if (!GraphicsEnvironment.isHeadless()) {
				BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
				return Toolkit.getDefaultToolkit().createCustomCursor(image, new Point(0, 0), name);
			}
		} catch (RuntimeException e) {
			// fall through: no custom cursors on this toolkit
		}
		return Cursor.getDefaultCursor();
	}

	/**
	 * Captures the pointer for {@code display}, replacing any other holder.
	 * Refused (returns false) while the display is hidden or destroyed, or while
	 * the window is not the focused window, so a background app never grabs the
	 * pointer.
	 */
	public boolean request(Display display) {
		if (display == null || display.isDestroyed() || !display.isEffectivelyVisible() || display.sleeping) {
			return false;
		}
		if (!focused.getAsBoolean() || visibleBounds(display) == null) {
			return false;
		}
		synchronized (stateLock) {
			if (owner == display) {
				return true;
			}
			resetTracking();
			owner = display;
		}
		Display.setFocused(display);
		panel.requestFocusInWindow();
		Vector2D anchor = anchor();
		if (anchor != null) {
			panel.getInputController().setLockedMousePosition(anchor.x, anchor.y);
		}
		panel.setCursor(blankCursor());
		checkPointer();
		return owner == display;
	}

	/** Releases the lock if {@code display} holds it. */
	public void release(Display display) {
		if (display != null && owner == display) {
			release();
		}
	}

	/** Releases the lock, whoever holds it. */
	public void release() {
		boolean wasLocked;
		synchronized (stateLock) {
			wasLocked = owner != null;
			owner = null;
			resetTracking();
		}
		if (wasLocked) {
			panel.resetCursor();
		}
	}

	public boolean isLocked() {
		return owner != null;
	}

	public boolean isLockedBy(Display display) {
		return display != null && owner == display;
	}

	public Display getOwner() {
		return owner;
	}

	/**
	 * Pointer movement in screen pixels since the last call, then cleared. Only the
	 * holder gets the movement; anyone else gets zeros.
	 */
	public double[] takeDelta(Display display) {
		// The render loop can consume native motion without waiting for AWT's screen queries.
		RelativeMotion stream = motion;
		if (stream != null && stream.active && display != null && display == owner && stream == motion) {
			return stream.drain();
		}
		synchronized (stateLock) {
			if (display == null || owner != display) {
				return new double[] { 0, 0 };
			}
			double[] delta = { pendingDX, pendingDY };
			pendingDX = 0;
			pendingDY = 0;
			return delta;
		}
	}

	/**
	 * Where the mouse is reported while locked, in panel coordinates: the middle of
	 * the visible part of the holder. Null when unlocked or the holder is not on
	 * screen.
	 */
	public Vector2D anchor() {
		Rectangle2D visible = visibleBounds(owner);
		return visible == null ? null : new Vector2D((float) visible.getCenterX(), (float) visible.getCenterY());
	}

	private Rectangle2D.Double visibleBounds(Display current) {
		if (current == null || current.bounds == null || current.getCamera() == null) {
			return null;
		}
		Rectangle2D.Double visible = current.bounds.getRectangle();
		if (current.clip != null) {
			Rectangle2D.intersect(visible, current.clip, visible);
		}
		Camera camera = current.getCamera();
		float zoom = Math.max(0.0001f, camera.zoom);
		visible.setRect((visible.x - camera.x) * zoom + panel.getWidth() / 2d,
				(visible.y - camera.y) * zoom + panel.getHeight() / 2d, visible.width * zoom, visible.height * zoom);
		Rectangle2D.intersect(visible, new Rectangle2D.Double(0, 0, panel.getWidth(), panel.getHeight()), visible);
		return visible.isEmpty() ? null : visible;
	}

	/** Ends the lock when its holder or the window can no longer keep it. Called every tick. */
	void validate() {
		Display current = owner;
		if (current == null) {
			windowLostSinceNanos = 0;
			return;
		}
		boolean holderOk = !current.isDestroyed() && current.isEffectivelyVisible() && !current.sleeping
				&& (!current.focusable || Display.getFocused() == current);
		if (!holderOk) {
			release(current);
			return;
		}
		if (focused.getAsBoolean()) {
			windowLostSinceNanos = 0;
			checkPointer();
			return;
		}
		suspend();
		long now = System.nanoTime();
		if (windowLostSinceNanos == 0) {
			windowLostSinceNanos = now;
		} else if (now - windowLostSinceNanos > FOCUS_GRACE_NANOS) {
			windowLostSinceNanos = 0;
			release(current);
		}
	}

	private void suspend() {
		synchronized (stateLock) {
			if (motion != null) {
				motion.close();
				motion = null;
			}
			last = null;
			pendingDX = pendingDY = 0;
		}
	}

	void onPointerEvent() {
		RelativeMotion stream = motion;
		if (stream == null || !stream.active) checkPointer();
	}

	/** Check immediately on input, and at most once per queued frame on the EDT. */
	void checkPointer() {
		if (SwingUtilities.isEventDispatchThread()) {
			samplePointer();
		} else if (checkQueued.compareAndSet(false, true)) {
			SwingUtilities.invokeLater(() -> {
				checkQueued.set(false);
				samplePointer();
			});
		}
	}

	private void samplePointer() {
		Display current = owner;
		if (current == null || !focused.getAsBoolean()) {
			return;
		}
		Rectangle2D visible = visibleBounds(current);
		if (visible == null) {
			release(current);
			return;
		}
		Point origin = new Point();
		SwingUtilities.convertPointToScreen(origin, panel);
		Point target = new Point(origin.x + (int) visible.getCenterX(), origin.y + (int) visible.getCenterY());
		double radius = Math.min(visible.getWidth(), visible.getHeight()) / 4;
		synchronized (stateLock) {
			if (owner != current) {
				return;
			}
			panel.getInputController().setLockedMousePosition((float) visible.getCenterX(), (float) visible.getCenterY());
			try {
				boolean starting = last == null;
				Point p = pointer.position();
				if (starting) motion = pointer.startRelative();
				boolean recenter;
				if (motion != null && (starting || motion.active)) {
					// The disconnected cursor can stay at the click. Moving it can add a
					// large artificial delta to the next mouse event on macOS.
					recenter = !visible.contains(p.x - origin.x, p.y - origin.y);
				} else {
					if (!starting) {
						pendingDX += p.x - last.x;
						pendingDY += p.y - last.y;
					}
					recenter = starting || !target.equals(lastTarget) || p.distance(target) >= radius;
				}
				last = p;
				if (recenter && !p.equals(target)) {
					pointer.move(target);
					// Check now. Two successive flicks can end at exactly the same pixel.
					if (pointer.position().equals(p)) {
						if (++failedWarps >= MAX_FAILED_WARPS) {
							throw new IllegalStateException("the system ignored cursor movement");
						}
						return;
					}
					if (motion != null) motion.warped(target.x - p.x, target.y - p.y);
					last = target;
				}
				failedWarps = 0;
				lastTarget = target;
				return;
			} catch (AWTException | RuntimeException e) {
				System.err.println("Pointer lock: cannot capture the cursor (" + e.getMessage() + ").");
			}
		}
		release(current);
	}

	private void resetTracking() {
		suspend();
		lastTarget = null;
		failedWarps = 0;
		windowLostSinceNanos = 0;
	}

	/** The native callback never waits on Swing, cursor positioning or a game tick. */
	static class RelativeMotion {
		volatile boolean active;
		private double dx, dy;
		private int warpX, warpY;

		synchronized void warped(int x, int y) {
			warpX += x;
			warpY += y;
		}

		synchronized void add(double x, double y) {
			if (warpX != 0 || warpY != 0) {
				// Some systems fold the warp into the next event. Only subtract
				// it when that leaves a smaller physical movement.
				double correctedX = x - warpX, correctedY = y - warpY;
				if (correctedX * correctedX + correctedY * correctedY < x * x + y * y) {
					x = correctedX;
					y = correctedY;
				}
				warpX = warpY = 0;
			}
			dx += x;
			dy += y;
		}

		synchronized double[] drain() {
			double[] result = { dx, dy };
			dx = dy = 0;
			return result;
		}

		void close() {
			active = false;
		}
	}

	interface PointerDevice {
		default RelativeMotion startRelative() { return null; }
		Point position();
		void move(Point target) throws AWTException;
	}

	private static final class DesktopPointer implements PointerDevice {
		private Robot robot;

		@Override
		public RelativeMotion startRelative() {
			if (Settings.isMac()) {
				try {
					return MacMouseMotion.start();
				} catch (LinkageError | RuntimeException unavailable) {
					System.err.println("Native mouse motion unavailable: " + unavailable);
				}
			}
			return null;
		}

		@Override
		public Point position() {
			return MouseInfo.getPointerInfo().getLocation();
		}

		@Override
		public void move(Point target) throws AWTException {
			if (Settings.isMac() && robot == null) {
				try {
					if (MacPointer.move(target.x, target.y)) {
						return;
					}
				} catch (LinkageError | RuntimeException unavailable) {
					// Native bindings unavailable. Fall back to AWT.
				}
			}
			if (robot == null) {
				robot = new Robot();
			}
			robot.mouseMove(target.x, target.y);
		}
	}
}
