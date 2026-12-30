package com.jinteractive.main;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.geom.Rectangle2D;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;

final class PointerLockTest {
	private static final class Pointer implements PointerLock.PointerDevice {
		Point position = new Point();
		boolean movable = true;
		boolean nativeInput;
		PointerLock.RelativeMotion motion;

		@Override public PointerLock.RelativeMotion startRelative() {
			if (!nativeInput) return null;
			motion = new PointerLock.RelativeMotion();
			motion.active = true;
			return motion;
		}

		@Override public Point position() { return new Point(position); }
		@Override public void move(Point target) {
			if (movable) position.setLocation(target);
		}
	}

	private final GraphicsPanel panel = new GraphicsPanel(60) {
		@Override public void init() { }
		@Override public void drawGui(Graphics2D g) { }
		@Override public void draw(Graphics2D g) { }
		@Override public void update(float delta) { }
		@Override public void onMouseDrag(ButtonType button) { }
	};
	private final Pointer pointer = new Pointer();
	private boolean focused = true;
	private final PointerLock lock = new PointerLock(panel, pointer, () -> focused);
	private final Camera camera = new Camera(panel, 200, 150);
	private final CanvasDisplay canvas = new CanvasDisplay(panel, camera, new Box(10, 20, 80, 40));

	private void runOnPanel(Runnable test) throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			// Focusing the canvas would otherwise start an SDL hardware scan for each pointer test.
			canvas.getInputSource().simulate(List.of());
			panel.setBounds(50, 70, 400, 300);
			try {
				test.run();
			} finally {
				lock.release();
				Display.setFocused(null);
				canvas.destroy();
			}
		});
	}

	@Test
	void steadyNativeMotionKeepsFractionalDeltasAcrossFramesWithoutMovingTheCursor() throws Exception {
		runOnPanel(() -> {
			pointer.nativeInput = true;
			Point click = new Point(68, 115);
			pointer.position.setLocation(click);
			assertTrue(lock.request(canvas));
			for (int frame = 0; frame < 240; frame++) {
				for (int event = 0; event < 8; event++) {
					pointer.motion.add(5.125, -0.25);
					lock.onPointerEvent();
				}
				lock.validate();
				assertTrue(lock.request(canvas));
				assertArrayEquals(new double[] { 41, -2 }, lock.takeDelta(canvas));
				assertArrayEquals(new double[2], lock.takeDelta(canvas));
				assertEquals(click, pointer.position);
			}
			lock.release();
			assertFalse(pointer.motion.active);
		});
	}

	@Test
	void nativeMotionIgnoresRepositioningAndStopsOnFocusLoss() throws Exception {
		runOnPanel(() -> {
			pointer.nativeInput = true;
			assertTrue(lock.request(canvas));
			assertEquals(new Point(100, 110), pointer.position);
			pointer.motion.add(101.5, 108);
			assertArrayEquals(new double[] { 1.5, -2 }, lock.takeDelta(canvas));

			PointerLock.RelativeMotion previous = pointer.motion;
			previous.add(10, 10);
			focused = false;
			lock.validate();
			assertFalse(previous.active);
			focused = true;
			lock.validate();
			previous.add(20, 20);
			assertNotSame(previous, pointer.motion);
			assertArrayEquals(new double[2], lock.takeDelta(canvas));
			pointer.motion.add(-0.5, 0.25);
			assertArrayEquals(new double[] { -0.5, 0.25 }, lock.takeDelta(canvas));
		});
	}

	@Test
	void usesVisibleCanvasAndFollowsChangesWithoutCreatingMotion() throws Exception {
		runOnPanel(() -> {
			camera.zoom = 2;
			canvas.bounds = new Box(80, 90, 70, 60);
			canvas.clip = new Rectangle2D.Double(80, 110, 60, 20);
			// After zoom and panel clipping the canvas spans x=0..80, y=70..110.
			assertTrue(lock.request(canvas));
			assertEquals(new Point(90, 160), pointer.position);
			assertEquals(40, panel.getInputController().mousex);
			assertEquals(90, panel.getInputController().mousey);
			canvas.clip.x += 10;
			lock.validate();
			assertEquals(new Point(100, 160), pointer.position);
			assertArrayEquals(new double[2], lock.takeDelta(canvas));

			canvas.clip.x = 500;
			lock.validate();
			assertFalse(lock.isLocked());
			assertFalse(lock.request(canvas));
		});
	}

	@Test
	void recoversEvenWithoutAnExitEventAndCountsEachMovementOnce() throws Exception {
		runOnPanel(() -> {
			assertTrue(lock.request(canvas));
			Point center = new Point(100, 110);
			assertEquals(center, pointer.position);
			for (int i = 0; i < 4; i++) {
				pointer.position.translate(500, -120);
				lock.validate();
				assertEquals(center, pointer.position);
			}
			assertArrayEquals(new double[] { 2000, -480 }, lock.takeDelta(canvas));
			lock.checkPointer();
			assertArrayEquals(new double[2], lock.takeDelta(canvas));
			pointer.position.translate(4, -3);
			lock.checkPointer();
			assertArrayEquals(new double[] { 4, -3 }, lock.takeDelta(canvas));
			lock.release();
			pointer.position.translate(500, 0);
			lock.validate();
			assertEquals(new Point(604, 107), pointer.position);
		});
	}

	@Test
	void doesNotRecenterWhileUnfocusedOrReportBackgroundMotion() throws Exception {
		runOnPanel(() -> {
			assertTrue(lock.request(canvas));
			focused = false;
			pointer.position.setLocation(800, 600);
			lock.checkPointer();
			lock.validate();
			assertEquals(new Point(800, 600), pointer.position);
			focused = true;
			lock.validate();
			assertEquals(new Point(100, 110), pointer.position);
			assertArrayEquals(new double[2], lock.takeDelta(canvas));
		});
	}

	@Test
	void releasesIfMovesAreBlockedAndAllowsLaterCapture() throws Exception {
		runOnPanel(() -> {
			pointer.movable = false;
			lock.request(canvas);
			for (int i = 0; i < 4; i++) lock.validate();
			assertFalse(lock.isLocked());
			pointer.movable = true;
			assertTrue(lock.request(canvas));
			assertEquals(new Point(100, 110), pointer.position);
		});
	}
}
