package com.jinteractive.main;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.OptionsDisplay;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.SpecializedOptionsDisplay;
import com.jinteractive.math.Vector2D;
import com.jinteractive.math.Vector3D;

public class Camera extends Vector2D implements InputModule {
	private static final long serialVersionUID = 1L;
	public static int GRIDSIZE = 128;
	public static Color GRIDCOLOR = new Color(125, 125, 125, 100);
	public static BasicStroke GRIDSTROKE = new BasicStroke(1);
	public static final BasicStroke RESETSTROKE = new BasicStroke(1);
	public boolean edgePan, canEdgePan = true;
	public float edgePanSpeed = 60;
	public GraphicsPanel graphicsPanel;
	public boolean enabled = true;
	private Vector2D velocity;
	public Vector2D target;
	private AffineTransform oldXForm;
	public Vector2D prefferedResolution;
	public boolean pan;
	private Vector2D panStart;
	public float damp = 2f;
	public boolean canPan;
	public boolean zoomInto = true;
	public boolean canZoom = true;
	public float zoom = 1f, zoomTarget = 1f;
	boolean zooming;
	public float maxZoom = 1f, minZoom = .25f;
	public boolean renderImage = true;
	public ButtonType panButton = ButtonType.MIDDLE;
	private boolean scrollNotZoom = true;
	private static final double PRECISE_SCROLL_EPSILON = .0001d;
	private static final long TRACKPAD_GESTURE_TIMEOUT_NANOS = 250_000_000L;
	private long trackpadGestureDeadlineNanos;
	// A trackpad pan gesture is owned by whatever was under the cursor when it began:
	// starting over a wheel-reserving display blocks the pan for the whole gesture,
	// while a pan that started elsewhere keeps going when it crosses such a display.
	private long panGestureDeadlineNanos;
	private boolean panGestureBlocked;

	public Camera(GraphicsPanel parent, float i, float j) {
		super(i, j);
		velocity = new Vector2D(0, 0);
		target = new Vector2D(i, j);
		this.graphicsPanel = parent;

	}

	public Camera(GraphicsPanel parent) {
		this(parent, 1, 1);
	}

	@Override
	public boolean equals(Object obj) {
		// TODO Auto-generated method stub
		return obj == this;
	}

	public void goTo(Vector2D waypoint) {
		target.set(waypoint);
		// zoomTarget = zoom;
	}

	public void teleport(Vector2D waypoint) {
		set(target.set(waypoint));
		// zoomTarget = zoom;
	}

	/** Align the grid to world coordinates while panning and zooming. */
	public void drawGrid(Graphics2D g2d) {
		float gap = GRIDSIZE;
		int vert = (int) ((graphicsPanel.getWidth() / gap / zoom) + 2);
		int hor = (int) ((graphicsPanel.getHeight() / gap / zoom) + 3);
		g2d.setStroke(GRIDSTROKE);
		g2d.setColor(GRIDCOLOR);

		for (int i = 0; i < vert; i += 1) {
			for (int j = (i % 2 == 0 ? 1 : 0); j < hor; j += 2) {
				float offx = -this.x % gap;
				float offy = -this.y % gap;
				g2d.drawRect((int) (-gap * i + offx + this.x), (int) (-gap * j + offy + this.y), (int) (gap),
						(int) (gap));
				g2d.drawRect((int) (gap * i + offx + this.x), (int) (gap * j + offy + this.y), (int) (gap),
						(int) (gap));
				g2d.drawRect((int) (-gap * i + offx + this.x), (int) (gap * j + offy + this.y), (int) (gap),
						(int) (gap));
				g2d.drawRect((int) (gap * i + offx + this.x), (int) (-gap * j + offy + this.y), (int) (gap),
						(int) (gap));
			}
		}
		g2d.setStroke(RESETSTROKE);
		g2d.setColor(Color.black);

	}

	public void drawCheckerboard(Graphics2D g2d) {
		float gap = GRIDSIZE;
		int vert = (int) ((graphicsPanel.getWidth() / gap / zoom) + 10);
		int hor = (int) ((graphicsPanel.getHeight() / gap / zoom) + 10);
		g2d.setStroke(GRIDSTROKE);
		GRIDCOLOR = new Color(GRIDCOLOR.getRed(), GRIDCOLOR.getGreen(), GRIDCOLOR.getBlue(), 255);
		g2d.setColor(GRIDCOLOR);

		for (int i = 0; i < vert; i += 1) {
			for (int j = (i % 2 == 0 ? 1 : 0); j < hor; j += 2) {
				float offx = -this.x % (gap * 2);
				float offy = -this.y % (gap * 2);
				g2d.fillRect((int) (-gap * i + offx + this.x), (int) (-gap * j + offy + this.y), (int) (gap),
						(int) (gap));
				g2d.fillRect((int) (gap * i + offx + this.x), (int) (gap * j + offy + this.y), (int) (gap),
						(int) (gap));
				g2d.fillRect((int) (-gap * i + offx + this.x), (int) (gap * j + offy + this.y), (int) (gap),
						(int) (gap));
				g2d.fillRect((int) (gap * i + offx + this.x), (int) (-gap * j + offy + this.y), (int) (gap),
						(int) (gap));
			}
		}
		g2d.setStroke(RESETSTROKE);
		g2d.setColor(Color.black);

	}

	public float isoRotation = 0;
	public Vector3D isoCenter = new Vector3D();

	public void drawIsoGrid(Graphics2D g2d) {
		float gap = GRIDSIZE;
		int vert = 2000;
		int hor = 2000;
		int width = (int) (hor * gap) / 2;
		int height = (int) (vert * gap) / 2;
		g2d.setStroke(GRIDSTROKE);
		g2d.setColor(GRIDCOLOR);
		float offx = -this.x % gap;
		float offy = -this.y % gap;

		// Vector2D m = getScreenMouse();
		// isoRotation = -m.x / 300;
		for (int j = -hor / 2; j <= hor / 2; j++) {
			// horizontal lines
			Vector2D s = new Vector2D(-width, (-gap * j));
			Vector2D e = new Vector2D(width, (-gap * j));

			// s = s.rotateAround(isoCenter, isoRotation);
			// e = e.rotateAround(isoCenter, isoRotation);

			Vector2D start = project(s.x, isoCenter.y, s.y);
			Vector2D end = project(e.x, isoCenter.y, e.y);

			g2d.drawLine((int) (start.x), (int) start.y, (int) (end.x), (int) end.y);

		}
		for (int i = -vert / 2; i <= vert / 2; i++) {
			// vertical lines
			Vector2D s = new Vector2D(-gap * i, -height);
			Vector2D e = new Vector2D(-gap * i, height);

			// s = s.rotateAround(isoCenter, isoRotation);
			// e = e.rotateAround(isoCenter, isoRotation);

			Vector2D start = project(s.x, isoCenter.y, s.y);
			Vector2D end = project(e.x, isoCenter.y, e.y);

			g2d.drawLine((int) start.x, (int) start.y, (int) end.x, (int) end.y);

		}

		g2d.setStroke(RESETSTROKE);
		g2d.setColor(Color.black);

	}

	public Vector3D unproject(Vector2D point) {
		float x = (float) ((point.x + point.y * Math.sqrt(3)) / 2);
		float y = (float) ((point.y * 2 - point.x * Math.sqrt(3)) / 4);
		float z = (float) ((point.x - point.y * Math.sqrt(3)) / 2);
		return new Vector3D(x, y, z).rotateAroundSigma(isoCenter, -isoRotation);
	}

	public Vector2D project(Vector3D point) {
		point = point.rotateAroundSigma(isoCenter, isoRotation);
		float isox = (float) ((point.x - point.z) / Math.sqrt(1));
		float isoy = (float) ((point.x + point.y * 4 + point.z) / Math.sqrt(3f));
		return new Vector2D(isox, isoy);
	}

	public Vector2D project(Vector2D point) {

		return project(new Vector3D(point.x, point.y, 0));
	}

	public Vector2D project(float x, float y, float z) {

		return project(new Vector3D(x, y, z));
	}

	public Vector2D project(float x, float y) {
		return project(new Vector3D(x, y, 0));
	}

	public Vector2D size = new Vector2D();
	public Vector2D offset = new Vector2D();
	private BufferedImage imageBuffer = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);

	public void bind(Graphics2D imageGraphics, int width, int height) {
		size.set(width, height);
		float scale = (int) (zoom * graphicsPanel.resolutionScale * 1000f) / 1000f;
		imageGraphics.scale(scale, scale);
		imageGraphics.translate(-(x), -(y));
	}

	public void bind(Graphics2D imageGraphics) {
		float scale = (int) (zoom * 10f) / 10f;

		size.set(graphicsPanel.getWidth(), graphicsPanel.getHeight());
		imageGraphics.scale(scale, scale);
		imageGraphics.translate(-(x), -(y));
	}

	public void unbind(Graphics2D g2d) {
	}

	public void cleanUp() {

	}

	public void tick(float delta) {
		if (enabled == false)
			return;
		if (isPointerCaptured()) {
			// A captured pointer belongs to its display; the view must not drift.
			pan = false;
			edgePan = false;
		}
		pan = canPan && pan;
		// zoomTarget = (float) roundNearQtr(zoomTarget);
		if (pan) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
			target = panStart.sub(getScreenMouse().mult(1 / zoom));
		} else if (edgePan && canEdgePan && Display.getHovered() == null) {
			Vector2D mouse = getScreenMouse();
			if (mouse.x < 128) {
				target.x -= edgePanSpeed;
			}
			if (mouse.x > graphicsPanel.getWidth() - 128) {
				target.x += edgePanSpeed;
			}
			if (mouse.y < 128) {
				target.y -= edgePanSpeed;
			}
			if (mouse.y > graphicsPanel.getHeight() - 128) {
				target.y += edgePanSpeed;
			}
		}

		damp = 1;
		velocity.set((target.sub(this).mult(damp)));

		set(add(velocity));

		if (canZoom) {
			if (isScrollNotZoom()) {
				target.y -= zoomTarget;
				zoomTarget = 0;
			} else {
				float zoomDelta = (zoomTarget - zoom);
				if (Math.abs(zoomDelta) > .00001f) {
					Vector2D mouseDiff = getWorldMouse().sub(this).add(offset);
					if (zoomInto) {
						set(add(mouseDiff.mult(zoomDelta / (zoom))));
						target.set(this);
					}
					zoom += zoomDelta;

				} else {
					zoom = zoomTarget;
				}
			}
		} else {
			zoomTarget = zoom;
		}

	}

	public void zoom(float delta) {

		if (canZoom) {

			zoomTarget += delta * zoom/3; // delta * zoom;
			// zoomTarget = (float) roundNearQtr(zoomTarget);
			zoomTarget = Math.min(maxZoom, Math.max(minZoom, zoomTarget));
		}

	}

	public void setZoomLimits(float minZoom, float maxZoom) {
		this.minZoom = minZoom;
		this.maxZoom = maxZoom;
	}

	public void startPan() {
		if (!pan) {
			panStart = add(getScreenMouse().mult(1 / zoom));
			pan = true;
		}
	}

	public void endPan() {
		pan = false;
	}

	/**
	 * True when the pointer is over UI that owns mouse input, so a press or wheel
	 * there must not move this camera: any display drawn through another camera
	 * (overlay windows, canvases), a display of this camera that reserves the
	 * gesture ({@link Display#blocksCameraPanAt}), or a captured pointer.
	 */
	public boolean isPointerOverOwningUi() {
		if (isPointerCaptured()) {
			return true;
		}
		Display hovered = Display.getHovered();
		if (hovered == null) {
			return false;
		}
		return hovered.getCamera() != this || hovered.blocksCameraPanAt(getWorldMouse());
	}

	private boolean isPointerCaptured() {
		PointerLock lock = graphicsPanel == null ? null : graphicsPanel.getPointerLock();
		return lock != null && lock.isLocked();
	}

	@Override
	public void onMouseDown(ButtonType button) {
		if (enabled == false)
			return;
		// The gesture belongs to whatever was under the pointer when it started: a drag that
		// begins on a window or canvas must not edge-pan or pan the view when it leaves it.
		boolean ownedByUi = isPointerOverOwningUi();
		switch (button) {
		case LEFT:
			edgePan = !ownedByUi;
			break;
		case MIDDLE:
			break;
		case RIGHT:
			break;

		}
		if (button == panButton && !ownedByUi) {
			startPan();
		}
	}

	public void onMouseUp(ButtonType button) {
		switch (button) {
		case LEFT:
			edgePan = false;
			break;
		case MIDDLE:
			break;
		case RIGHT:
			break;
		}
		if (button == panButton) {
			endPan();
		}
	}

	@Override
	public void onMouseDrag(ButtonType button) {
		// TODO Auto-generated method stub

	}

	@Override
	public void onScroll(int amount, boolean horizontal, boolean control) {
		onScroll(amount, amount, horizontal, control);
	}

	@Override
	public void onScroll(int amount, double preciseAmount, boolean horizontal, boolean control) {
		if (enabled == false || isPointerCaptured())
			return;
		if (!control && isTrackpadPanning()
				&& (Settings.trackpadMode || isMacTrackpadScroll(amount, preciseAmount, horizontal))) {
			panGestureDeadlineNanos = System.nanoTime() + TRACKPAD_GESTURE_TIMEOUT_NANOS;
			panByScroll(preciseAmount, horizontal);
			return;
		}
		Display hovered = Display.getHovered();
		if (hovered != null && hovered.getCamera() != this) {
			return;
		}
		boolean zoomBlocked = hovered != null && (hovered.blocksCameraZoomAt(getWorldMouse())
				|| hovered.blocksCameraPanAt(getWorldMouse()));
		for (int i = 0; i < graphicsPanel.getDisplays().size(); i++) {
			Display display = graphicsPanel.getDisplays().get(i);
			if (display.scrollable && display.visible && display.hidden == false
					&& display.getBounds().contains(display.getCamera().getWorldMouse())) {
				return;
			}
		}

		boolean trackpadScroll = Settings.trackpadMode || isMacTrackpadScroll(amount, preciseAmount, horizontal);
		if (control || !trackpadScroll) {
			boolean hoveredLock = false;
			for (int i = 0; i < graphicsPanel.getDisplays().size(); i++) {
				Display display = graphicsPanel.getDisplays().get(i);
				if (display.getCamera() == this && display instanceof SpecializedOptionsDisplay) {
					if (Display.getHovered() == display && display.hidden == false && display.visible == true) {
						hoveredLock = true;
						break;
					}
				}
			}
			float delta = (float) preciseAmount / 4f;
			if (!hoveredLock && !zoomBlocked) {
				if (isScrollNotZoom()
						&& (canZoom && Display.getHovered() instanceof SpecializedOptionsDisplay == false)) {
					zoomTarget = (delta);
				} else {
					zoom(delta);
				}
			}
		} else {
			long now = System.nanoTime();
			if (now > panGestureDeadlineNanos) {
				// Trackpad gestures that begin over a display that reserves the wheel
				// (e.g. a node's text box) belong to that display, not to the camera.
				panGestureBlocked = zoomBlocked;
			}
			panGestureDeadlineNanos = now + TRACKPAD_GESTURE_TIMEOUT_NANOS;
			if (!panGestureBlocked) {
				panByScroll(preciseAmount, horizontal);
			}
		}

	}

	private void panByScroll(double preciseAmount, boolean horizontal) {
		if (!canPan) {
			return;
		}
		float moveSpeed = 80f;
		if (horizontal) {
			target.x += (float) -preciseAmount * moveSpeed / zoom;
		} else {
			target.y += (float) -preciseAmount * moveSpeed / zoom;
		}
	}

	/**
	 * True while a trackpad scroll gesture that started outside any wheel-reserving
	 * display is panning this camera. Displays it crosses should not consume it.
	 */
	public boolean isTrackpadPanning() {
		return canPan && !panGestureBlocked && System.nanoTime() <= panGestureDeadlineNanos;
	}

	@Override
	public void onMagnify(double amount) {
		if (!enabled || !canZoom || !java.lang.Double.isFinite(amount) || amount == 0d || isPointerCaptured()) {
			return;
		}
		Display hovered = Display.getHovered();
		if (hovered != null && hovered.getCamera() != this) {
			return;
		}
		if (hovered != null
				&& (hovered.blocksCameraZoomAt(getWorldMouse()) || hovered.blocksCameraPanAt(getWorldMouse()))) {
			return;
		}

		float baseZoom = isScrollNotZoom() ? zoom : zoomTarget;
		float magnifiedZoom = (float) (baseZoom * Math.exp(amount));
		magnifiedZoom = Math.min(maxZoom, Math.max(minZoom, magnifiedZoom));
		if (isScrollNotZoom()) {
			applyZoomImmediately(magnifiedZoom);
		} else {
			zoomTarget = magnifiedZoom;
		}
	}

	private void applyZoomImmediately(float newZoom) {
		float zoomDelta = newZoom - zoom;
		if (Math.abs(zoomDelta) <= .00001f) {
			zoom = newZoom;
			return;
		}
		if (zoomInto) {
			Vector2D mouseDiff = getWorldMouse().sub(this).add(offset);
			set(add(mouseDiff.mult(zoomDelta / zoom)));
			target.set(this);
		}
		zoom = newZoom;
	}

	private boolean isMacTrackpadScroll(int amount, double preciseAmount, boolean horizontal) {
		if (!Settings.isMac()) {
			return false;
		}

		long now = System.nanoTime();
		boolean highResolution = Math.abs(preciseAmount - amount) > PRECISE_SCROLL_EPSILON;
		if (horizontal || highResolution) {
			// Some events in the middle of a trackpad gesture land on an exact integer.
			// Keep treating those events as part of the same gesture for a short period.
			trackpadGestureDeadlineNanos = now + TRACKPAD_GESTURE_TIMEOUT_NANOS;
		}
		return now <= trackpadGestureDeadlineNanos;
	}

	@Deprecated
	public Vector2D getScreenMouse() {
		return graphicsPanel.getInputController().getMouse().clone();
	}

	public Vector2D getWorldMouse() {
		// screenToWorld only reads its argument, so the extra defensive clone that
		// getScreenMouse() makes is pure garbage on a path called many times per
		// display per tick.
		return screenToWorld(graphicsPanel.getInputController().getMouse()).clone();
	}

	private Vector2D worldCoords = new Vector2D();

	/** Return the world position in a reusable vector. Copy it before the next call. */
	public Vector2D screenToWorld(Vector2D screenCoordinates) {
		float x = ((this.x - (size.x * .5f)) + screenCoordinates.x - (this.x * (1f - zoom))) * (1f / zoom);
		float y = ((this.y - (size.y * .5f)) + screenCoordinates.y - (this.y * (1f - zoom))) * (1f / zoom);

		return worldCoords.set(x, y);
	}

	public Vector2D worldToScreen(Vector2D worldCoordinates) {
		return worldCoordinates.mult(zoom).add(size.mult(.5f)).sub(this.mult(zoom));
	}

	public boolean isScrollNotZoom() {
		return scrollNotZoom;
	}

	public void setScrollNotZoom(boolean scrollNotZoom) {
		if (this.scrollNotZoom != scrollNotZoom) {
			if (scrollNotZoom) {
				zoomTarget = 0;
			} else {
				zoomTarget = zoom;
			}
			this.scrollNotZoom = scrollNotZoom;
		}
	}

	public BufferedImage getImageBuffer() {
		return imageBuffer;
	}

	public void setImageBuffer(BufferedImage imageBuffer) {
		this.imageBuffer = imageBuffer;
	}

}
