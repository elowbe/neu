package com.jinteractive.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.math.Vector2D;

/** Headless regression checks for automatic macOS trackpad scroll handling. */
public final class CameraTrackpadTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		Settings.trackpadMode = false;
		Display.setHovered(null);
		GraphicsPanel panel = createPanel();
		if (Settings.isMac()) {
			check(panel.getInputController().hasNativeMagnificationListener(),
					"the macOS magnification listener must be registered; run Java with "
							+ "--add-exports=java.desktop/com.apple.eawt.event=ALL-UNNAMED");
		}

		Camera preciseCamera = createCamera(panel);
		float preciseStartY = preciseCamera.target.y;
		float preciseStartZoom = preciseCamera.zoomTarget;
		preciseCamera.onScroll(-1, -.25d, false, false);
		if (Settings.isMac()) {
			check(preciseCamera.target.y > preciseStartY,
					"a fractional macOS scroll must pan the camera");
			check(preciseCamera.zoomTarget == preciseStartZoom,
					"a fractional macOS scroll must not zoom the camera");

			float latchedStartY = preciseCamera.target.y;
			preciseCamera.onScroll(-1, -1d, false, false);
			check(preciseCamera.target.y > latchedStartY,
					"integer deltas inside a detected trackpad gesture must keep panning");
		}

		Settings.trackpadMode = true;
		Camera blockedCamera = createCamera(panel);
		Display.setHovered(createWheelBlockingDisplay(blockedCamera));
		float blockedStartY = blockedCamera.target.y;
		blockedCamera.onScroll(-1, -.25d, false, false);
		check(blockedCamera.target.y == blockedStartY,
				"a trackpad scroll starting over a display that reserves the wheel must not pan the camera");
		Display.setHovered(null);
		blockedCamera.onScroll(-1, -.25d, false, false);
		check(blockedCamera.target.y == blockedStartY,
				"a gesture that started over a wheel-reserving display must stay with it after leaving it");

		Camera crossingCamera = createCamera(panel);
		crossingCamera.onScroll(-1, -.25d, false, false);
		check(crossingCamera.isTrackpadPanning(), "a trackpad scroll over empty space must start a pan gesture");
		float crossingStartY = crossingCamera.target.y;
		Display.setHovered(createWheelBlockingDisplay(crossingCamera));
		crossingCamera.onScroll(-1, -.25d, false, false);
		Display.setHovered(null);
		check(crossingCamera.target.y > crossingStartY,
				"an in-progress pan must keep going when it crosses a wheel-reserving display");
		Settings.trackpadMode = false;

		Camera mouseCamera = createCamera(panel);
		float mouseStartY = mouseCamera.target.y;
		float mouseStartZoom = mouseCamera.zoomTarget;
		mouseCamera.onScroll(-1, -1d, false, false);
		check(mouseCamera.target.y == mouseStartY, "an integer mouse-wheel event must not pan");
		check(mouseCamera.zoomTarget < mouseStartZoom, "an integer mouse-wheel event must retain zoom behavior");

		Camera pinchCamera = createCamera(panel);
		float pinchStartZoom = pinchCamera.zoomTarget;
		pinchCamera.onMagnify(Math.log(1.2d));
		check(pinchCamera.zoomTarget > pinchStartZoom, "pinching out must increase the camera zoom target");
		pinchCamera.onMagnify(Math.log(.8d));
		check(pinchCamera.zoomTarget < pinchStartZoom, "pinching in must decrease the camera zoom target");

		Camera scrollingCamera = new Camera(panel);
		scrollingCamera.canZoom = true;
		scrollingCamera.setZoomLimits(.25f, 4f);
		scrollingCamera.setScrollNotZoom(false);
		scrollingCamera.setScrollNotZoom(true);
		float scrollingStartZoom = scrollingCamera.zoom;
		scrollingCamera.onMagnify(Math.log(1.2d));
		check(scrollingCamera.zoom > scrollingStartZoom,
				"pinching must zoom when ordinary wheel input is reserved for scrolling");

		System.out.println("Camera trackpad tests passed");
	}

	private static Camera createCamera(GraphicsPanel panel) {
		Camera camera = new Camera(panel);
		camera.canPan = true;
		camera.setZoomLimits(.25f, 4f);
		camera.setScrollNotZoom(false);
		return camera;
	}

	private static Display createWheelBlockingDisplay(Camera camera) {
		Display display = new Display() {
			private static final long serialVersionUID = 1L;

			@Override public boolean blocksCameraZoomAt(Vector2D point) { return true; }
			@Override public void draw(Graphics2D g2d) { }
			@Override public void think(Float delta) { }
			@Override public void onFocus() { }
			@Override public void onMouseDown(Vector2D mouse, ButtonType button) { }
			@Override public void onMouseUp(Vector2D mouse, ButtonType button) { }
			@Override public void onScroll(Vector2D mouse, int amount) { }
		};
		display.setCamera(camera);
		return display;
	}

	private static GraphicsPanel createPanel() {
		return new GraphicsPanel(60) {
			private static final long serialVersionUID = 1L;

			@Override public void init() { }
			@Override public void drawGui(Graphics2D graphics) { }
			@Override public void draw(Graphics2D graphics) { }
			@Override public void update(float delta) { }
			@Override public void onMouseDrag(ButtonType button) { }
		};
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
