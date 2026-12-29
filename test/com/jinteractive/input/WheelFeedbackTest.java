package com.jinteractive.input;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLHaptic.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;

class WheelFeedbackTest {
	private static final class Motor implements WheelOutput.Driver {
		double torque;
		int updates, closed;

		@Override public void update(double torque, WheelFeedback settings, long deadline) {
			this.torque = torque;
			updates++;
		}

		@Override public void close() { closed++; }
	}

	@Test
	void signedFiniteSdlSteeringEffect() {
		try (var stack = MemoryStack.stackPush()) {
			var effect = SdlWheelEffect.constant(stack, (short) -1234);
			assertEquals(SDL_HAPTIC_CONSTANT, effect.type());
			assertEquals(SDL_HAPTIC_STEERING_AXIS, effect.constant().direction().type());
			assertEquals(-1234, effect.constant().level());
			assertEquals(120, effect.constant().length());
			assertEquals(0, effect.constant().delay());
			assertEquals(0, effect.constant().button());
		}
	}

	@Test
	void settingsAndVirtualFramesNeverStartAnEffect() {
		var settings = WheelFeedback.from(Map.of("gain", 2, "torque", -3, "damper", -1, "road", 1,
				"trueForce", true, "frequency", 2000));
		assertEquals(.5, settings.gain());
		assertEquals(-1, settings.torque());
		assertEquals(0, settings.damper());
		assertEquals(500, settings.frequency());
		assertTrue(WheelFeedback.from(Map.of("vibration", 1)).silent());
		assertTrue(WheelFeedback.from(Map.of("gain", 0, "torque", 1)).silent());
		for (var bad : List.of(Map.of("gain", Double.NaN), Map.of("torque", Double.POSITIVE_INFINITY),
				Map.of("force", 1), Map.of("trueForce", 1), Map.of("torque", "on")))
			assertThrows(IllegalArgumentException.class, () -> WheelFeedback.from(bad));

		InputSource source = new InputSource();
		source.setFocused(true);
		source.simulate(List.of(Controller.virtual(1, "wheel", Map.of(), List.of())));
		try (var reader = source.open()) {
			GameInput frame = reader.read();
			assertFalse(frame.wheelFeedback(1, settings));
			assertFalse(frame.controller(1).canForceFeedback());
			assertFalse(frame.controller(1).canTrueForce());
			assertThrows(IllegalArgumentException.class, () -> frame.wheelFeedback(0, settings));
			assertFalse(frame.wheelFeedback(2, Map.of("torque", .1)));
			frame.stopWheelFeedback(1);
		}
	}

	@Test
	void springDamperSlewOwnershipSwitchAndExpiry() {
		Motor sdl = new Motor(), tf = new Motor();
		Object owner = new Object(), other = new Object();
		var centering = WheelFeedback.from(Map.of("spring", .2, "damper", .3, "gain", .1));
		var texture = WheelFeedback.from(Map.of("trueForce", true, "torque", 1, "vibration", .25, "invert", true));
		try (WheelOutput output = new WheelOutput(() -> sdl, () -> tf)) {
			long now = 1_000_000_000L;
			assertEquals("off", output.mode());
			assertTrue(output.request(owner, centering, now));
			output.tick(.25, now);
			assertEquals("sdl", output.mode());
			assertEquals(-.005, sdl.torque, .00001);
			output.tick(.27, now += 8_000_000);
			assertTrue(sdl.torque < -.0054); // opposes positive velocity as well as position
			assertFalse(output.request(other, texture, now));
			output.stop(other);
			output.tick(.27, now += 8_000_000);
			assertEquals("sdl", output.mode());
			assertTrue(output.request(owner, texture, now));
			output.tick(.27, now);
			assertEquals(1, sdl.closed);
			assertEquals("trueforce", output.mode());
			assertEquals(-.024, tf.torque, .00001);
			output.tick(.27, now + WheelOutput.TIMEOUT);
			assertEquals(1, tf.closed);
			assertEquals("off", output.mode());
			assertTrue(output.request(other, centering, now + WheelOutput.TIMEOUT));
			output.tick(-.25, now + WheelOutput.TIMEOUT);
			assertEquals(.005, sdl.torque, .00001);
			output.stop(other);
			output.tick(-.25, now + WheelOutput.TIMEOUT + 1);
			assertEquals(2, sdl.closed);
			assertEquals("off", output.mode());
		}
	}

	@Test
	void failedOrMissingDeviceNeverFallsThroughToAnotherMotor() {
		AtomicInteger opens = new AtomicInteger();
		Motor sdl = new Motor();
		var settings = WheelFeedback.from(Map.of("trueForce", true, "vibration", .2));
		try (var output = new WheelOutput(() -> sdl, () -> {
			opens.incrementAndGet();
			throw new IllegalStateException("Unavailable");
		})) {
			assertTrue(output.request(this, settings, 100));
			output.tick(0, 100);
			assertEquals("error", output.mode());
			assertTrue(output.error().contains("Unavailable"));
			assertFalse(output.request(this, settings, 101));
			output.tick(0, 101);
			assertEquals(1, opens.get());
			output.stop(this);
			output.tick(0, 102);
			assertEquals("", output.error());
			assertEquals(0, sdl.updates);
		}
		try (var output = new WheelOutput(() -> sdl, null)) {
			assertFalse(output.request(this, settings, 100));
			output.tick(0, 100);
			assertEquals("error", output.mode());
			assertEquals(0, sdl.updates);
		}
	}
}
