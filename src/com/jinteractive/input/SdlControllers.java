package com.jinteractive.input;

import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLGamepad.*;
import static org.lwjgl.sdl.SDLHIDAPI.*;
import static org.lwjgl.sdl.SDLHaptic.SDL_IsJoystickHaptic;
import static org.lwjgl.sdl.SDLInit.*;
import static org.lwjgl.sdl.SDLJoystick.*;
import static org.lwjgl.sdl.SDLProperties.SDL_GetBooleanProperty;
import static org.lwjgl.sdl.SDLStdinc.SDL_free;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Owns the joystick handles and their optional feedback drivers on the SDL polling thread. */
final class SdlControllers implements AutoCloseable {
	private final Map<Integer, Device> slots = new TreeMap<>();
	private long lastScan;
	private boolean closed, haptics, hid;
	private int hidGeneration;

	SdlControllers() {
		if (!SDL_InitSubSystem(SDL_INIT_GAMEPAD)) throw new IllegalStateException(SDL_GetError());
		SDL_SetGamepadEventsEnabled(false);
		SDL_SetJoystickEventsEnabled(false);
		// Haptics are optional. No haptic effect is opened until the game requests force.
		haptics = SDL_InitSubSystem(SDL_INIT_HAPTIC);
	}

	synchronized List<Controller> read() {
		SDL_UpdateGamepads();
		boolean removed = slots.values().removeIf(device -> {
			if (SDL_JoystickConnected(device.joystick)) return false;
			device.close();
			return true;
		});
		long now = System.nanoTime();
		if (removed || lastScan == 0 || now - lastScan >= 200_000_000L) {
			scan(removed);
			lastScan = now;
		}
		List<Controller> devices = new ArrayList<>(slots.size());
		for (Device device : slots.values()) devices.add(device.read());
		return List.copyOf(devices);
	}

	private void scan(boolean changed) {
		IntBuffer ids = SDL_GetJoysticks();
		if (ids == null) return;
		try {
			for (int i = 0; i < ids.limit(); i++) {
				int id = ids.get(i);
				if (slots.values().stream().anyMatch(device -> device.id == id)) continue;
				long pad = SDL_IsGamepad(id) ? SDL_OpenGamepad(id) : 0;
				long joystick = pad != 0 ? SDL_GetGamepadJoystick(pad) : SDL_OpenJoystick(id);
				if (joystick == 0) {
					if (pad != 0) SDL_CloseGamepad(pad);
					continue; // Disappeared or busy. Retry next scan.
				}
				int slot = 1;
				while (slots.containsKey(slot)) slot++;
				slots.put(slot, new Device(slot, id, joystick, pad, haptics));
				changed = true;
			}
		} finally {
			SDL_free(ids);
		}
		if (slots.values().stream().noneMatch(d -> d.trueForceCandidate || d.g920Candidate)) return;
		if (!hid) hid = SDL_hid_init() == 0;
		if (!hid) return;
		int generation = SDL_hid_device_change_count();
		if (!changed && generation == hidGeneration) return;
		hidGeneration = generation;
		for (Device d : slots.values()) {
			if (d.g920Candidate) {
				boolean shared = slots.values().stream().anyMatch(other -> other != d && other.vendor == d.vendor
						&& other.product == d.product && !SDL_IsJoystickVirtual(other.id));
				d.resolveG920(shared);
				continue;
			}
			if (!d.trueForceCandidate) continue;
			String serial = SDL_GetJoystickSerial(d.joystick);
			boolean shared = false, ambiguous = false;
			for (Device other : slots.values()) {
				if (other == d || !other.trueForceCandidate || other.product != d.product) continue;
				shared = true;
				if (serial == null || serial.isBlank() || serial.equals(SDL_GetJoystickSerial(other.joystick))) {
					ambiguous = true;
					break;
				}
			}
			d.resolveTrueForce(serial, shared, ambiguous);
		}
	}

	synchronized boolean feedback(Object owner, int id, WheelFeedback request) {
		for (Device device : slots.values()) {
			if (device.id == id && device.output != null)
				return device.output.request(owner, request, System.nanoTime());
		}
		return false;
	}

	synchronized void stopFeedback(Object owner, int id) {
		for (Device device : slots.values()) {
			if ((id == 0 || device.id == id) && device.output != null) device.output.stop(owner);
		}
	}

	synchronized boolean rumble(int id, double low, double high, int ms) {
		if (!Double.isFinite(low) || !Double.isFinite(high)) return false;
		for (Device device : slots.values()) {
			if (device.id == id && device.canRumble)
				return SDL_RumbleJoystick(device.joystick, strength(low), strength(high), Math.clamp(ms, 0, 5000));
		}
		return false;
	}

	private static short strength(double value) {
		return (short) Math.round(Math.clamp(value, 0, 1) * 65535);
	}

	@Override
	public synchronized void close() {
		if (closed) return;
		closed = true;
		for (Device device : slots.values()) device.close();
		slots.clear();
		if (hid) SDL_hid_exit();
		if (haptics) SDL_QuitSubSystem(SDL_INIT_HAPTIC);
		SDL_QuitSubSystem(SDL_INIT_GAMEPAD);
	}

	private static final class Device {
		final long joystick, pad;
		final int slot, id, vendor, product, axisCount, buttonCount, hatCount;
		final String name, type;
		final boolean canRumble, steering, trueForceCandidate, g920Candidate;
		final WheelProfile wheel;
		WheelOutput output;
		TrueForceHid.Endpoint endpoint;
		String g920Path;

		Device(int slot, int id, long joystick, long pad, boolean haptics) {
			this.slot = slot;
			this.id = id;
			this.joystick = joystick;
			this.pad = pad;
			vendor = Short.toUnsignedInt(SDL_GetJoystickVendor(joystick));
			product = Short.toUnsignedInt(SDL_GetJoystickProduct(joystick));
			String reported = SDL_GetJoystickName(joystick);
			name = reported == null ? "Controller " + slot : reported;
			axisCount = Math.max(0, SDL_GetNumJoystickAxes(joystick));
			buttonCount = Math.max(0, SDL_GetNumJoystickButtons(joystick));
			hatCount = Math.max(0, SDL_GetNumJoystickHats(joystick));
			canRumble = SDL_GetBooleanProperty(SDL_GetJoystickProperties(joystick),
					SDL_PROP_JOYSTICK_CAP_RUMBLE_BOOLEAN, false);
			wheel = WheelProfile.detect(name.toLowerCase(Locale.ROOT), vendor, product, axisCount,
					SDL_GetJoystickType(joystick) == SDL_JOYSTICK_TYPE_WHEEL);
			type = wheel != null ? wheel.type() : pad != 0 ? "gamepad" : "joystick";
			boolean physicalWheel = type.equals("wheel") && !SDL_IsJoystickVirtual(id);
			steering = physicalWheel && haptics && SDL_IsJoystickHaptic(joystick);
			g920Candidate = physicalWheel && !steering && G920Hid.supported(vendor, product);
			trueForceCandidate = physicalWheel && TrueForceHid.supported(vendor, product);
			if (physicalWheel) output = createOutput(null);
		}

		private WheelOutput createOutput(TrueForceHid.Endpoint part) {
			return new WheelOutput(steering ? () -> new SdlWheelEffect(joystick) : null,
					part != null ? () -> new TrueForce(() -> new TrueForceHid(part)) : null);
		}

		void resolveG920(boolean shared) {
			String path;
			try {
				path = shared ? null : G920Hid.find();
			} catch (RuntimeException | LinkageError failure) {
				path = null;
			}
			if (Objects.equals(path, g920Path)) return;
			output.close();
			g920Path = path;
			output = new WheelOutput(path == null ? null : () -> new G920Effect(new G920Hid(g920Path)), null);
		}

		void resolveTrueForce(String serial, boolean shared, boolean ambiguous) {
			TrueForceHid.Endpoint part;
			try {
				part = ambiguous ? null : TrueForceHid.find(product, serial, shared);
			} catch (RuntimeException | LinkageError failure) {
				part = null; // Never lose steering input because an optional HID interface failed.
			}
			if (!Objects.equals(part, endpoint)) {
				output.close();
				endpoint = part;
				output = createOutput(part);
			}
		}

		Controller read() {
			Map<String, Double> axes = new HashMap<>();
			Set<String> buttons = new HashSet<>();
			for (int i = 0; i < axisCount; i++) axes.put("axis" + i, normalize(SDL_GetJoystickAxis(joystick, i)));
			for (int i = 0; i < buttonCount; i++) {
				if (SDL_GetJoystickButton(joystick, i)) buttons.add("button" + i);
			}
			for (int i = 0; i < hatCount; i++) {
				int hat = SDL_GetJoystickHat(joystick, i);
				for (int d = 0; d < 4; d++) {
					if ((hat & (1 << d)) == 0) continue;
					String direction = Controller.DIRECTIONS.get(d);
					buttons.add("hat" + i + direction);
					if (i == 0 && pad == 0) buttons.add("dpad" + direction);
				}
			}
			if (pad != 0) {
				for (int i = 0; i < Controller.BUTTONS.size(); i++) {
					if (SDL_GetGamepadButton(pad, i)) buttons.add(Controller.BUTTONS.get(i));
				}
				for (int i = 0; i < Controller.AXES.size(); i++)
					axes.put(Controller.AXES.get(i), normalize(SDL_GetGamepadAxis(pad, i)));
			}
			if (wheel != null) wheel.apply(axes);
			if (output != null) output.tick(axes.get("steering"), System.nanoTime());
			return new Controller(slot, id, name, type, vendor, product, axisCount, buttonCount, hatCount,
					axes, buttons, canRumble, steering || g920Path != null, endpoint != null,
					output == null ? "off" : output.mode(), output == null ? "" : output.error());
		}

		void close() {
			if (output != null) output.close();
			// SDL_GetGamepadJoystick returns a borrowed handle.
			if (pad != 0) SDL_CloseGamepad(pad);
			else SDL_CloseJoystick(joystick);
		}
	}

	private static double normalize(short value) {
		return value / (value < 0 ? 32768d : 32767d);
	}
}
