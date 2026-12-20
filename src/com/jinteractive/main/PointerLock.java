package com.jinteractive.main;

import java.awt.AWTException;
import java.awt.Cursor;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;

import javax.swing.SwingUtilities;

import com.jinteractive.gui.Display;
import com.jinteractive.math.Vector2D;

/**
 * Pointer capture for one {@link GraphicsPanel}, like the browser Pointer Lock
 * API: while a display holds the lock the cursor is hidden, the reported mouse
 * position stays on that display (so hover, clicks and the wheel keep going to
 * it), and movement is delivered as relative deltas through
 * {@link #takeDelta(Display)}, with no screen edge to stop it.
 *
 * <p>
 * AWT has no relative mouse input, so the real pointer is moved back to the
 * middle of the panel with {@link Robot} whenever it strays. Events that were
 * already queued when it moved are told apart from those that come after (an
 * event belongs to the side it is nearer to), so no movement is lost or counted
 * twice. If the platform refuses to move the pointer (for example macOS without
 * accessibility permission), deltas keep flowing from the raw positions until
 * the pointer reaches the screen edge.
 *
 * <p>
 * The lock ends when the owner asks, when Escape is pressed, when the window
 * loses focus, or when the owner is destroyed, hidden or loses keyboard focus;
 * {@link GraphicsPanel#tick(float)} checks this every frame.
 */
public final class PointerLock {
	private static final long WARP_TIMEOUT_NANOS = 250_000_000L;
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
	private Robot robot;
	private boolean robotUnavailable;
	private boolean warpingDisabled;
	/** Last pointer position seen while locked, in panel coordinates. */
	private Point last;
	/** Where the pointer was when it was last moved back to the middle; null when no move is pending. */
	private Point warpFrom;
	private Point warpTarget;
	private long warpStartedNanos;
	private int failedWarps;
	private double pendingDX, pendingDY;

	PointerLock(GraphicsPanel panel) {
		this.panel = panel;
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
		if (!panel.isShowing() || !isWindowFocused()) {
			return false;
		}
		synchronized (stateLock) {
			owner = display;
			resetTracking();
		}
		Display.setFocused(display);
		panel.requestFocusInWindow();
		Vector2D anchor = anchor();
		if (anchor != null) {
			panel.getInputController().setLockedMousePosition(anchor.x, anchor.y);
		}
		panel.setCursor(blankCursor());
		SwingUtilities.invokeLater(this::warpToCenterIfLocked);
		return true;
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
		Display current = owner;
		if (current == null || current.bounds == null || current.getCamera() == null) {
			return null;
		}
		Rectangle2D.Double visible = new Rectangle2D.Double(current.bounds.position.x, current.bounds.position.y,
				current.bounds.size.x, current.bounds.size.y);
		if (current.clip != null) {
			Rectangle2D.intersect(visible, current.clip, visible);
		}
		if (visible.width <= 0 || visible.height <= 0) {
			visible.setRect(current.bounds.position.x, current.bounds.position.y, current.bounds.size.x,
					current.bounds.size.y);
		}
		Camera camera = current.getCamera();
		float zoom = Math.max(0.0001f, camera.zoom);
		float x = (float) ((visible.getCenterX() - camera.x) * zoom + panel.getWidth() / 2f);
		float y = (float) ((visible.getCenterY() - camera.y) * zoom + panel.getHeight() / 2f);
		return new Vector2D(x, y);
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
		if (panel.isShowing() && isWindowFocused()) {
			windowLostSinceNanos = 0;
			return;
		}
		long now = System.nanoTime();
		if (windowLostSinceNanos == 0) {
			windowLostSinceNanos = now;
		} else if (now - windowLostSinceNanos > FOCUS_GRACE_NANOS) {
			windowLostSinceNanos = 0;
			release(current);
		}
	}

	/** Takes a pointer event (event thread) while locked. */
	void onPointerEvent(MouseEvent event) {
		if (owner == null || event == null) {
			return;
		}
		Point p = event.getPoint();
		synchronized (stateLock) {
			if (owner == null) {
				return;
			}
			if (last == null) {
				last = p;
				maybeWarp(p);
				return;
			}
			if (warpFrom != null) {
				if (p.distanceSq(warpTarget) < p.distanceSq(warpFrom)) {
					// First event after the pointer moved back to the middle.
					accumulate(p.x - warpTarget.x, p.y - warpTarget.y);
					warpFrom = null;
					failedWarps = 0;
				} else {
					// Still queued from before the move.
					accumulate(p.x - last.x, p.y - last.y);
					if (System.nanoTime() - warpStartedNanos > WARP_TIMEOUT_NANOS) {
						warpFrom = null;
						if (++failedWarps >= MAX_FAILED_WARPS) {
							warpingDisabled = true;
							System.err.println("Pointer lock: the pointer cannot be moved on this system; "
									+ "relative movement stops at the screen edge.");
						}
					}
				}
				last = p;
				if (warpFrom == null) {
					maybeWarp(p);
				}
				return;
			}
			accumulate(p.x - last.x, p.y - last.y);
			last = p;
			maybeWarp(p);
		}
	}

	private void accumulate(double dx, double dy) {
		pendingDX += dx;
		pendingDY += dy;
	}

	private void resetTracking() {
		last = null;
		warpFrom = null;
		warpTarget = null;
		pendingDX = 0;
		pendingDY = 0;
		failedWarps = 0;
	}

	/** Moves the pointer back to the middle once it is far enough out that a fast flick could leave the window. */
	private void maybeWarp(Point p) {
		if (warpingDisabled) {
			return;
		}
		Point center = panelCenter();
		int threshold = Math.max(24, Math.min(panel.getWidth(), panel.getHeight()) / 4);
		if (p.distance(center) <= threshold) {
			return;
		}
		if (warp(center)) {
			warpFrom = p;
			warpTarget = center;
			warpStartedNanos = System.nanoTime();
		}
	}

	private void warpToCenterIfLocked() {
		synchronized (stateLock) {
			if (owner == null || warpingDisabled) {
				return;
			}
			Point before = panel.getMousePosition();
			Point center = panelCenter();
			if (warp(center)) {
				if (before != null && last == null) {
					// Events still queued from before the move are measured from where the pointer was.
					last = before;
				}
				if (last != null && last.distance(center) > 2) {
					warpFrom = last;
					warpTarget = center;
					warpStartedNanos = System.nanoTime();
				}
			}
		}
	}

	private Point panelCenter() {
		return new Point(panel.getWidth() / 2, panel.getHeight() / 2);
	}

	private boolean warp(Point panelPoint) {
		Robot r = robot();
		if (r == null) {
			warpingDisabled = true;
			return false;
		}
		try {
			Point screen = panel.getLocationOnScreen();
			r.mouseMove(screen.x + panelPoint.x, screen.y + panelPoint.y);
			return true;
		} catch (RuntimeException e) {
			// Not on screen (yet); try again on a later event.
			return false;
		}
	}

	private Robot robot() {
		if (robot == null && !robotUnavailable) {
			try {
				robot = new Robot();
				robot.setAutoDelay(0);
			} catch (AWTException | RuntimeException e) {
				robotUnavailable = true;
				System.err.println("Pointer lock: cannot move the pointer (" + e.getMessage()
						+ "); relative movement stops at the screen edge.");
			}
		}
		return robot;
	}

	private boolean isWindowFocused() {
		java.awt.Window window = SwingUtilities.getWindowAncestor(panel);
		return window != null && window.isFocused();
	}
}
