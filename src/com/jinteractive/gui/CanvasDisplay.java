package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.AffineTransform;
import java.util.EnumSet;
import java.util.Locale;

import com.jinteractive.input.GameInput;
import com.jinteractive.input.InputSource;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.PointerLock;
import com.jinteractive.math.Vector2D;

public class CanvasDisplay extends Display implements KeyListener {

	/** When the canvas captures the pointer (see {@link PointerLock}). */
	public enum MouseCapture {
		/** Never; the script may still call {@link CanvasDisplay#requestPointerLock()}. */
		OFF,
		/** A click on the canvas captures the pointer; Escape releases it. */
		CLICK,
		/** Only when the script calls {@link CanvasDisplay#requestPointerLock()}. */
		SCRIPT;

		public static MouseCapture parse(Object value, MouseCapture fallback) {
			if (value instanceof MouseCapture capture) {
				return capture;
			}
			if (value == null) {
				return fallback;
			}
			String key = value.toString().trim().toLowerCase(Locale.ROOT).replaceAll("[\\s_\\-]", "");
			switch (key) {
			case "off":
			case "none":
			case "false":
			case "no":
				return OFF;
			case "click":
			case "onclick":
			case "true":
			case "yes":
				return CLICK;
			case "script":
			case "manual":
				return SCRIPT;
			default:
				return fallback;
			}
		}
	}

	public Canvas canvas;
	private final InputSource inputSource = new InputSource();
	private final InputSource.Reader inputReader = inputSource.open();
	private volatile GameInput input = GameInput.EMPTY;
	/** Buttons pressed inside the canvas, so their release is delivered even if the mouse left it. */
	private final EnumSet<ButtonType> pressedButtons = EnumSet.noneOf(ButtonType.class);
	public volatile MouseCapture mouseCapture = MouseCapture.OFF;
	private float preferredWidth, preferredHeight;
	private volatile boolean filling;
	private volatile float pointerDeltaX, pointerDeltaY;
	private Vector2D lastPointer;

	public CanvasDisplay(GraphicsPanel weaver, Camera camera, Box bounds) {
		super(weaver, camera, bounds);
		preferredWidth = bounds.size.x;
		preferredHeight = bounds.size.y;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		clipBounds = true;
		movable = false;
		// Focusable so a click on the canvas claims keyboard input; keys are only
		// forwarded while this canvas is the focused display.
		focusable = true;

	}

	public void draw(Graphics2D g2d) {
		if (canvas != null) {
			Font f = g2d.getFont();
			Color c = g2d.getColor();
			AffineTransform t = g2d.getTransform();
			try {
				canvas.draw(g2d);
			} catch (Exception e) {
			}
			g2d.setColor(c);
			g2d.setFont(f);
			g2d.setTransform(t);
		}
	}

	@Override
	public void think(Float delta) {
		updatePointerDelta();
		if (canvas != null) {
			inputSource.setFocused(acceptsInput());
			input = inputReader.read();
			canvas.tick(delta);
		}
	}

	/** The same immutable frame is available to tick, draw and the GPU worker. */
	public GameInput getInput() {
		return input;
	}

	public InputSource getInputSource() {
		return inputSource;
	}

	public boolean acceptsInput() {
		return isFocused() && isEnabled() && graphicsPanel.hasInputFocus();
	}

	public void clearInput() {
		inputSource.setFocused(false);
		if (canvas != null) canvas.inputLost();
	}

	// ------------------------------------------------------------------
	// Size: a canvas has the size it was created with, unless a container
	// (a window whose only content it is) makes it fill the space it has.
	// ------------------------------------------------------------------

	/** Sets the size the canvas has when it is not filling a container. */
	public void setPreferredSize(float width, float height) {
		preferredWidth = Math.max(1, width);
		preferredHeight = Math.max(1, height);
		if (!filling) {
			bounds.size.set(preferredWidth, preferredHeight);
		}
	}

	public float getPreferredWidth() {
		return preferredWidth;
	}

	public float getPreferredHeight() {
		return preferredHeight;
	}

	/**
	 * Makes the canvas exactly {@code width x height}, for a container that fills
	 * its space with it. A width or height of zero or less goes back to the
	 * preferred size.
	 */
	public void setFillSize(float width, float height) {
		if (width <= 0 || height <= 0) {
			filling = false;
			bounds.size.set(preferredWidth, preferredHeight);
		} else {
			// A sole game canvas can be played without first reaching for a mouse.
			if (!filling && getFocused() == null && isEnabled()) setFocused(this);
			filling = true;
			bounds.size.set(width, height);
		}
	}

	/** True while a container sizes the canvas (it should then draw edge to edge, without its own frame). */
	public boolean isFilling() {
		return filling;
	}

	// ------------------------------------------------------------------
	// Pointer capture
	// ------------------------------------------------------------------

	/**
	 * Captures the pointer: it is hidden, stays on this canvas, and its movement
	 * arrives through {@link #getPointerDeltaX()}/{@link #getPointerDeltaY()}.
	 * Escape, switching windows or hiding the canvas releases it. Returns false
	 * when the capture is refused (the canvas is hidden or the window is in the
	 * background).
	 */
	public boolean requestPointerLock() {
		return !isDestroyed() && graphicsPanel.getPointerLock().request(this);
	}

	public void exitPointerLock() {
		graphicsPanel.getPointerLock().release(this);
	}

	public boolean isPointerLocked() {
		return graphicsPanel.getPointerLock().isLockedBy(this);
	}

	/**
	 * Horizontal pointer movement during the last frame, in screen pixels. While
	 * captured this is the raw movement (it does not stop at the canvas or screen
	 * edge); otherwise it is how far the mouse moved over the view.
	 */
	public float getPointerDeltaX() {
		return pointerDeltaX;
	}

	/** Vertical pointer movement during the last frame, in screen pixels (down is positive). */
	public float getPointerDeltaY() {
		return pointerDeltaY;
	}

	private void updatePointerDelta() {
		PointerLock lock = graphicsPanel.getPointerLock();
		if (lock.isLockedBy(this)) {
			double[] delta = lock.takeDelta(this);
			pointerDeltaX = (float) delta[0];
			pointerDeltaY = (float) delta[1];
			lastPointer = null;
			return;
		}
		Camera camera = getCamera();
		Vector2D mouse = camera == null ? null : camera.getWorldMouse();
		if (mouse == null || lastPointer == null) {
			pointerDeltaX = 0;
			pointerDeltaY = 0;
		} else {
			float zoom = camera.zoom;
			pointerDeltaX = (mouse.x - lastPointer.x) * zoom;
			pointerDeltaY = (mouse.y - lastPointer.y) * zoom;
		}
		lastPointer = mouse;
	}

	/** The canvas takes every gesture that starts over it; the view behind it never pans or zooms. */
	@Override
	public boolean blocksCameraPanAt(Vector2D point) {
		return point != null && bounds.contains(point);
	}

	@Override
	public boolean blocksCameraZoomAt(Vector2D point) {
		return blocksCameraPanAt(point);
	}

	/** While focused, plain keys go to the canvas only (see {@link Display#ownsKeyboard()}). */
	@Override
	public boolean ownsKeyboard() {
		return true;
	}

	public void destroy() {
		if (isDestroyed()) return;
		graphicsPanel.removeKeyListener(this);
		graphicsPanel.getPointerLock().release(this);
		inputSource.setFocused(false);
		inputReader.close();
		input = GameInput.EMPTY;
		super.destroy();
		if (canvas != null) {
			canvas.destroy();
		}

	}

	@Override
	public void onFocus() {
		inputSource.setFocused(acceptsInput());
	}

	@Override
	public void onBlur() {
		clearInput();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (canvas != null && isHovered()) {
			// Presses carry modifier keys (SHIFT_LEFT) but releases do not (LEFT): track the button itself.
			pressedButtons.add(button.base());
			canvas.mouseDown(button);
			// The capturing click is delivered first, so the script can tell it apart (not yet locked).
			if (mouseCapture == MouseCapture.CLICK && !isPointerLocked()) {
				requestPointerLock();
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		boolean pressedHere = pressedButtons.remove(button.base());
		if (canvas != null && (pressedHere || isHovered())) {
			canvas.mouseUp(button);
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (canvas != null && isHovered()) {
			canvas.scroll(amount);
		}
	}

	/** Deliver scripted events to this canvas only, bypassing the panel's keyboard focus. */
	public void playtestKey(KeyEvent event) {
		boolean down = event.getID() == KeyEvent.KEY_PRESSED;
		inputSource.playtestKey(event.getKeyCode(), down);
		if (canvas == null || isDestroyed()) return;
		if (down) canvas.keyDown(event);
		else canvas.keyUp(event);
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (canvas != null && !inputSource.isPlaytesting() && acceptsInput()) {
			inputSource.setFocused(true);
			inputSource.key(e.getKeyCode(), true);
			canvas.keyDown(e);
		}
	}

	@Override
	public void keyReleased(KeyEvent e) {
		if (inputSource.isPlaytesting()) return;
		inputSource.key(e.getKeyCode(), false);
		if (canvas != null && isFocused()) {
			canvas.keyUp(e);
		}
	}

	@Override
	public void keyTyped(KeyEvent e) {
	}

}
