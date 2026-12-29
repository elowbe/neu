package com.jinteractive.input;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLInit.*;
import static org.lwjgl.sdl.SDLJoystick.*;

import java.util.List;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDL_VirtualJoystickDesc;
import org.lwjgl.sdl.SDL_VirtualJoystickDescRumbleCallback;
import org.lwjgl.system.MemoryStack;

/** Exercise the packaged SDL binding, including mapped and unmapped devices, without physical hardware. */
class SdlControllersTest {
	@Test
	void sendsBothRumbleMotorsAndRejectsDetachedDevices() {
		int[] motors = new int[2];
		try (var callback = SDL_VirtualJoystickDescRumbleCallback.create((data, low, high) -> {
			motors[0] = Short.toUnsignedInt(low);
			motors[1] = Short.toUnsignedInt(high);
			return true;
		}); SdlControllers backend = new SdlControllers(); MemoryStack stack = MemoryStack.stackPush()) {
			var descriptor = SDL_VirtualJoystickDesc.calloc(stack);
			SDL_INIT_INTERFACE(descriptor);
			descriptor.name(stack.UTF8("Rumble test")).nbuttons((short) 1).Rumble(callback);
			int id = SDL_AttachVirtualJoystick(descriptor);
			assertNotEquals(0, id);
			try {
				assertTrue(find(backend.read(), id).canRumble());
				assertTrue(backend.rumble(id, .5, 2, 200));
				assertArrayEquals(new int[] { 32768, 65535 }, motors);
				assertTrue(backend.rumble(id, 0, 0, 0));
				assertArrayEquals(new int[] { 0, 0 }, motors);
			} finally {
				SDL_DetachVirtualJoystick(id);
			}
			backend.read();
			assertFalse(backend.rumble(id, .5, .5, 200));
		}
	}

	@Test
	void workerKeepsSlotsOnBlurAndPlaytestAndStopsAfterLastReader() throws Exception {
		InputSource source = new InputSource();
		source.setFocused(true);
		try (var reader = source.open(); MemoryStack stack = MemoryStack.stackPush()) {
			reader.awaitFirstSample();
			assertEquals("", reader.read().getError());
			int first = attach(stack, "Player one", SDL_JOYSTICK_TYPE_GAMEPAD, 6, 0, 0);
			int second = attach(stack, "Player two", SDL_JOYSTICK_TYPE_GAMEPAD, 6, 0, 0);
			try {
				await(() -> reader.read().getControllers().stream().anyMatch(device -> device.id() == second));
				int slot = find(reader.read().getControllers(), second).slot();
				assertTrue(SDL_DetachVirtualJoystick(first));
				await(() -> reader.read().getControllers().stream().noneMatch(device -> device.id() == first));
				source.setFocused(false);
				assertFalse(reader.read().connected(0));
				long joystick = SDL_GetJoystickFromID(second);
				assertTrue(SDL_SetJoystickVirtualButton(joystick, 0, true));
				await(() -> SDL_GetJoystickButton(joystick, 0));
				assertFalse(reader.read().down("south"));
				source.setFocused(true);
				await(() -> reader.read().down("south", slot));
				assertEquals(second, reader.read().controller(slot).id());
				source.simulate(List.of());
				assertFalse(reader.read().connected(0));
				source.simulate(null);
				reader.awaitFirstSample();
				assertEquals(second, reader.read().controller(slot).id());
			} finally {
				if (SDL_IsJoystickVirtual(first)) SDL_DetachVirtualJoystick(first);
				SDL_DetachVirtualJoystick(second);
			}
		}
		await(() -> SDL_WasInit(SDL_INIT_GAMEPAD) == 0);
	}

	private static void await(BooleanSupplier check) throws InterruptedException {
		long start = System.nanoTime();
		while (!check.getAsBoolean()) {
			if (System.nanoTime() - start > 3_000_000_000L) fail("Timed out waiting for SDL controller state");
			Thread.sleep(5);
		}
	}

	@Test
	void virtualG920CannotDriveAPhysicalMotor() {
		try (SdlControllers backend = new SdlControllers(); MemoryStack stack = MemoryStack.stackPush()) {
			int id = attach(stack, "Logitech G920", SDL_JOYSTICK_TYPE_WHEEL, 4, 0x046d, 0xc262);
			try {
				assertFalse(find(backend.read(), id).canForceFeedback());
				assertFalse(backend.feedback(this, id, WheelFeedback.from(java.util.Map.of("torque", .1))));
			} finally {
				SDL_DetachVirtualJoystick(id);
			}
		}
	}

	@Test
	void hotplugMappedPadAndLogitechWheel() throws Exception {
		try (SdlControllers backend = new SdlControllers(); MemoryStack stack = MemoryStack.stackPush()) {
			int pad = attach(stack, "Neu virtual gamepad", SDL_JOYSTICK_TYPE_GAMEPAD, 6, 0, 0);
			int wheel = attach(stack, "Logitech G29", SDL_JOYSTICK_TYPE_WHEEL, 4, 0x046d, 0xc24f);
			try {
				List<Controller> first = backend.read();
				Controller player = find(first, pad);
				Controller driver = find(first, wheel);
				assertEquals("gamepad", player.type());
				assertEquals("wheel", driver.type());
				assertFalse(driver.canForceFeedback());
				assertFalse(driver.canTrueForce());
				assertFalse(backend.feedback(this, wheel, WheelFeedback.from(java.util.Map.of("torque", .1))));
				assertNotEquals(player.slot(), driver.slot());
				long joystick = SDL_GetJoystickFromID(wheel);
				assertTrue(SDL_SetJoystickVirtualAxis(joystick, 1, Short.MAX_VALUE));
				assertTrue(SDL_SetJoystickVirtualAxis(joystick, 2, Short.MAX_VALUE));
				assertTrue(SDL_SetJoystickVirtualAxis(joystick, 3, Short.MAX_VALUE));
				assertEquals(0, find(backend.read(), wheel).axis("throttle"));
				assertTrue(SDL_SetJoystickVirtualAxis(joystick, 0, Short.MIN_VALUE));
				assertTrue(SDL_SetJoystickVirtualAxis(joystick, 2, Short.MIN_VALUE));
				assertTrue(SDL_SetJoystickVirtualAxis(joystick, 3, (short) 0));
				assertTrue(SDL_SetJoystickVirtualButton(joystick, 18, true));
				assertTrue(SDL_SetJoystickVirtualHat(joystick, 0, (byte) SDL_HAT_RIGHTUP));
				long gamepad = SDL_GetJoystickFromID(pad);
				assertTrue(SDL_SetJoystickVirtualButton(gamepad, 0, true));
				assertTrue(SDL_SetJoystickVirtualAxis(gamepad, 0, Short.MAX_VALUE));
				assertTrue(SDL_SetJoystickVirtualAxis(gamepad, 5, Short.MAX_VALUE));
				List<Controller> moved = backend.read();
				Controller p1 = find(moved, pad);
				assertTrue(p1.button("south"));
				assertTrue(p1.button("button0"));
				assertEquals(1, p1.axis("leftX"));
				assertEquals(1, p1.axis("rt"));
				Controller p2 = find(moved, wheel);
				assertEquals(-1, p2.axis("steering"));
				assertEquals(1, p2.axis("throttle"));
				assertEquals(.5, p2.axis("brake"), .001);
				assertEquals(0, p2.axis("clutch"));
				assertTrue(p2.button("button18"));
				assertTrue(p2.button("hat0up"));
				assertTrue(p2.button("hat0right"));
				assertTrue(SDL_DetachVirtualJoystick(pad));
				List<Controller> unplugged = backend.read();
				assertTrue(unplugged.stream().noneMatch(device -> device.id() == p1.id()));
				assertEquals(driver.slot(), find(unplugged, wheel).slot());
				int pedals = attach(stack, "USB pedals", SDL_JOYSTICK_TYPE_UNKNOWN, 3, 0, 0);
				try {
					Thread.sleep(240);
					Controller replacement = find(backend.read(), pedals);
					assertEquals(player.slot(), replacement.slot());
					assertEquals("pedals", replacement.type());
				} finally {
					SDL_DetachVirtualJoystick(pedals);
				}
			} finally {
				if (SDL_IsJoystickVirtual(pad)) SDL_DetachVirtualJoystick(pad);
				SDL_DetachVirtualJoystick(wheel);
			}
		}
	}

	private static Controller find(List<Controller> devices, int id) {
		return devices.stream().filter(device -> device.id() == id).findFirst().orElseThrow();
	}

	private static int attach(MemoryStack stack, String name, int type, int axes, int vendor, int product) {
		var descriptor = SDL_VirtualJoystickDesc.calloc(stack);
		SDL_INIT_INTERFACE(descriptor);
		descriptor.name(stack.UTF8(name)).type((short) type).naxes((short) axes).nbuttons((short) 24)
				.nhats((short) 1).vendor_id((short) vendor).product_id((short) product);
		int id = SDL_AttachVirtualJoystick(descriptor);
		assertNotEquals(0, id, org.lwjgl.sdl.SDLError.SDL_GetError());
		return id;
	}
}
