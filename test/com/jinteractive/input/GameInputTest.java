package com.jinteractive.input;

import static java.awt.event.KeyEvent.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class GameInputTest {
	private static InputSource simulation() {
		InputSource source = new InputSource();
		source.simulate(List.of());
		source.setFocused(true);
		return source;
	}

	@Test
	void multipleReadersShareTapsAndIgnoreKeyRepeat() {
		InputSource source = simulation();
		try (var canvas = source.open(); var node = source.open()) {
			source.key(VK_SPACE, true);
			GameInput held = canvas.read();
			assertTrue(held.down("key:SPACE"));
			assertTrue(held.pressed("key:VK_SPACE"));
			source.key(VK_SPACE, true);
			assertFalse(canvas.read().pressed("key:space"));
			source.key(VK_SPACE, false);
			assertTrue(canvas.read().released("key:space"));
			assertTrue(held.down("key:SPACE")); // still a frozen frame
			source.key(VK_SPACE, true);
			source.key(VK_SPACE, false);
			GameInput tap = node.read();
			assertEquals(2, tap.signal("key:SPACE|south", 0, -1, .5).pressCount());
			assertTrue(tap.pressed("key:SPACE|south"));
			assertTrue(tap.released("key:SPACE|south"));
			assertFalse(tap.down("key:SPACE"));
			assertFalse(node.read().released("key:SPACE"));
			source.key(VK_A, true);
			assertEquals(-1, canvas.read().axis("-key:A|key:D|leftX"));
			source.key(VK_D, true);
			assertEquals(0, canvas.read().axis("-key:A|key:D|leftX"));
			source.setFocused(false);
			assertTrue(canvas.read().released("key:A"));
			assertFalse(node.read().pressed("key:A"));
			source.key(VK_A, true);
			source.setFocused(true);
			assertFalse(canvas.read().down("key:A"));
		}
	}

	@Test
	void playtestKeepsScriptedInputAcrossBlurAndRestoresFocusRules() {
		InputSource source = new InputSource();
		try (var canvas = source.open(); var node = source.open()) {
			source.beginPlaytest();
			source.playtestKey(VK_W, true);
			source.simulate(List.of(Controller.virtual(1, "gamepad", Map.of(), List.of("south"))));
			assertTrue(canvas.read().pressed("key:W"));
			source.setFocused(true);
			source.key(VK_W, false);
			source.key(VK_A, true);
			source.setFocused(false);
			GameInput held = canvas.read();
			assertTrue(held.down("key:W"));
			assertFalse(held.down("key:A"));
			assertTrue(held.down("south"));
			assertFalse(held.released("south"));
			assertTrue(node.read().pressed("south"));
			source.endPlaytest();
			source.key(VK_A, true);
			GameInput released = canvas.read();
			assertTrue(released.released("key:W"));
			assertTrue(released.released("south"));
			assertFalse(released.down("key:A"));
			assertFalse(node.read().connected(1));
			assertFalse(source.isPlaytesting());
		}
	}

	@Test
	void simultaneousPlayersAnalogThresholdsDriftAndSwaps() {
		InputSource source = simulation();
		try (var reader = source.open()) {
			Controller second = Controller.virtual(2, "gamepad", Map.of("leftX", -.6, "rt", .4), List.of("cross"));
			source.simulate(List.of(Controller.virtual(1, "gamepad", Map.of("leftX", .1), List.of()), second));
			GameInput both = reader.read();
			assertEquals(2, both.getActiveSlot());
			assertEquals(0, both.axis("leftX", 1));
			assertEquals(-.5, both.axis("left_stick_x", 2, .2), 1e-6);
			assertTrue(both.pressed("south", 2));
			assertFalse(both.down("A", 1));
			assertTrue(both.signal("rightTrigger", 2, 0, .35).pressed());
			assertFalse(both.down("rt", 2));
			assertTrue(both.controller(2).button("A"));
			assertFalse(both.controller(2).rumble(1, 1, 100));
			assertThrows(UnsupportedOperationException.class, () -> both.controller(2).axes().clear());
			source.key(VK_SPACE, true);
			source.simulate(List.of(Controller.virtual(1, "gamepad", Map.of("leftX", .12), List.of()), second));
			GameInput keyboard = reader.read();
			assertEquals("keyboard", keyboard.getActiveDevice());
			assertFalse(keyboard.pressed("key:SPACE|south")); // action was already held
			source.simulate(List.of(Controller.virtual(1, "gamepad", Map.of("leftX", .7), List.of())));
			GameInput first = reader.read();
			assertEquals(1, first.getActiveSlot());
			assertEquals("gamepad", first.getActiveDevice());
			assertFalse(first.connected(2));
			assertFalse(first.controller(2).connected());
			assertTrue(first.released("south", 2));
			assertFalse(first.released("key:SPACE|south"));
			source.key(VK_SPACE, false);
			source.simulate(List.of());
			GameInput unplugged = reader.read();
			assertTrue(unplugged.released("key:SPACE|south"));
			assertEquals("keyboard", unplugged.getActiveDevice());
			assertEquals(0, unplugged.axis("axis2[1,-1]", 2));
			assertFalse(unplugged.connected(0));
		}
	}

	@Test
	void radialDeadzoneAndNormalizedDiagonals() {
		InputSource source = simulation();
		try (var reader = source.open()) {
			source.simulate(List.of(Controller.virtual(2, "gamepad", Map.of("leftX", .3, "leftY", -.4), List.of())));
			GameInput frame = reader.read();
			assertEquals(0, frame.vector("leftX", "leftY", 2, .5).x);
			var movement = frame.vector("leftX", "leftY", 2, .2);
			assertEquals(.225, movement.x, 1e-5);
			assertEquals(-.3, movement.y, 1e-5);
			source.key(VK_W, true);
			source.key(VK_D, true);
			var diagonal = reader.read().vector("key:D", "-key:W");
			assertEquals(1, Math.hypot(diagonal.x, diagonal.y), 1e-5);
		}
	}

	@Test
	void rawHardwareCalibrationAndValidation() {
		InputSource source = simulation();
		try (var reader = source.open()) {
			source.simulate(List.of(Controller.virtual(4, "joystick", Map.of("axis5", -.5, "axis3", 1),
					List.of("button43", "hat1up", "hat1left"))));
			GameInput frame = reader.read();
			assertEquals(.75, frame.axis("axis5[1,-1]", 4));
			assertEquals(.5, frame.axis("axis5[0,-1]"));
			assertEquals(0, frame.axis("axis5[0,1]"));
			assertEquals(0, frame.axis("axis3[1,-1]"));
			assertEquals(0, frame.axis("axis6[1,-1]"));
			assertEquals(.5, frame.axis("-axis5"));
			assertTrue(frame.down("button43"));
			assertTrue(frame.pressed("hat1Up"));
			assertTrue(frame.pressed("hat1left"));
			for (String invalid : List.of("key:bogus", "bogus", "button", "axis-1", "button-2", "hat-2up",
					"axis5[1,1]", "axis0[NaN,1]", "axis4|"))
				assertThrows(IllegalArgumentException.class, () -> frame.axis(invalid));
			assertThrows(IllegalArgumentException.class, () -> frame.axis("leftX", 0, 1));
			assertThrows(IllegalArgumentException.class, () -> frame.signal("lt", -1, 0, .5));
			assertThrows(IllegalArgumentException.class, () -> frame.signal("lt", 1, 0, 0));
		}
	}

	@Test
	void wheelProfilesCombinedPedalsSeparateUnitsAndRestPolarity() {
		for (int product : List.of(0xc262, 0xc266, 0xc26e, 0xc268)) {
			WheelProfile wheel = WheelProfile.detect("usb", 0x046d, product, 4, false);
			var axes = new HashMap<>(Map.of("axis0", -.25, "axis1", 1d, "axis2", -1d, "axis3", 0d));
			wheel.apply(axes);
			assertEquals(-.25, axes.get("steering"));
			assertEquals(0, axes.get("throttle"));
			assertEquals(0, axes.get("brake"));
			assertEquals(0, axes.get("clutch"));
			axes.put("axis1", -1d);
			axes.put("axis2", .5);
			wheel.apply(axes);
			assertEquals(1, axes.get("throttle"));
			assertEquals(.75, axes.get("brake"));
		}
		WheelProfile combined = WheelProfile.detect("racing wheel", 0, 0, 2, false);
		var axes = new HashMap<>(Map.of("axis0", 0d, "axis1", -.8));
		combined.apply(axes);
		assertEquals(.8, axes.get("throttle"));
		assertEquals(0, axes.get("brake"));
		axes.put("axis1", .5);
		combined.apply(axes);
		assertEquals(0, axes.get("throttle"));
		assertEquals(.5, axes.get("brake"));
		assertEquals("pedals", WheelProfile.detect("usb pedals", 0, 0, 3, false).type());
		assertNull(WheelProfile.detect("logitech dual action", 0x046d, 0, 4, false));
	}
}
