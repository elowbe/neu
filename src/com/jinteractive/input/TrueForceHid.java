package com.jinteractive.input;

import static org.lwjgl.sdl.SDLHIDAPI.*;
import static org.lwjgl.sdl.SDLHints.*;
import static org.lwjgl.system.MemoryUtil.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.lwjgl.sdl.SDL_hid_device_info;
import org.lwjgl.system.Platform;

/** Resolve a wheel to its separate USB texture interface. Never write to its joystick or pedal interface. */
final class TrueForceHid implements TrueForce.Port {
	static final int LOGITECH = 0x046d;
	private final long device;

	static boolean supported(int vendor, int product) {
		return vendor == LOGITECH && switch (product) {
			case 0xc266, 0xc26e, 0xc268, 0xc272, 0xc276 -> true; // G923, PRO, RS50 in PC mode
			default -> false;
		};
	}

	record Endpoint(String path, String serial, int product) {}

	static Endpoint match(List<Endpoint> endpoints, String serial, boolean sharedModel) {
		Endpoint match = null;
		for (Endpoint part : endpoints) {
			boolean hasSerial = serial != null && !serial.isBlank() && !part.serial().isBlank();
			if (hasSerial && !serial.equals(part.serial()) || !hasSerial && sharedModel) continue;
			if (match != null && !match.equals(part)) return null;
			match = part;
		}
		return match;
	}

	/** Called on an SDL device change, with a specific supported VID/PID filter. */
	static Endpoint find(int product, String serial, boolean sharedModel) {
		if (!supported(LOGITECH, product)) return null;
		// SDL normally filters out vendor-specific usage pages, including TRUEFORCE.
		String hint = SDL_HINT_HIDAPI_ENUMERATE_ONLY_CONTROLLERS;
		String previous = SDL_GetHint(hint);
		SDL_hid_device_info head = null;
		try {
			SDL_SetHint(hint, "0");
			head = SDL_hid_enumerate((short) LOGITECH, (short) product);
			List<Endpoint> endpoints = new ArrayList<>();
			for (var info = head; info != null; info = SDL_hid_device_info.createSafe(
					memGetAddress(info.address() + SDL_hid_device_info.NEXT))) {
				Endpoint part = identify(info, product);
				if (part != null) endpoints.add(part);
			}
			return match(endpoints, serial, sharedModel);
		} finally {
			if (head != null) SDL_hid_free_enumeration(head);
			if (previous == null) SDL_ResetHint(hint);
			else SDL_SetHint(hint, previous);
		}
	}

	static Endpoint identify(SDL_hid_device_info info, int product) {
		if (info == null || !supported(Short.toUnsignedInt(info.vendor_id()), product)
				|| Short.toUnsignedInt(info.product_id()) != product || info.bus_type() != SDL_HID_API_BUS_USB
				|| Short.toUnsignedInt(info.usage_page()) != 0xfffd || Short.toUnsignedInt(info.usage()) != 0xfd01
				|| (info.interface_number() != 2 && info.interface_number() != -1)
				|| memGetAddress(info.address() + SDL_hid_device_info.PATH) == 0) return null;
		return new Endpoint(info.pathString(), serial(info), product);
	}

	// HID serials are optional wchar_t strings. LWJGL's UTF-16 accessor only fits Windows.
	private static String serial(SDL_hid_device_info info) {
		long ptr = memGetAddress(info.address() + SDL_hid_device_info.SERIAL_NUMBER);
		if (ptr == 0) return "";
		if (Platform.get() == Platform.WINDOWS) return memUTF16(ptr);
		StringBuilder result = new StringBuilder();
		for (int i = 0; i < 256; i++) {
			int code = memGetInt(ptr + 4L * i);
			if (code == 0) break;
			result.appendCodePoint(code);
		}
		return result.toString();
	}

	TrueForceHid(Endpoint endpoint) {
		device = SDL_hid_open_path(endpoint.path());
		if (device == 0) throw new IllegalStateException("Cannot open TRUEFORCE. Check USB permissions and other wheel apps.");
		try {
			// A hot-plug can recycle a device path between enumeration and open.
			if (!Objects.equals(identify(SDL_hid_get_device_info(device), endpoint.product()), endpoint))
				throw new IllegalStateException("TRUEFORCE device changed during connection.");
		} catch (RuntimeException | LinkageError failure) {
			close();
			throw failure;
		}
	}

	@Override public void write(ByteBuffer report) {
		if (SDL_hid_write(device, report) != report.remaining())
			throw new IllegalStateException("TRUEFORCE write failed.");
	}

	@Override public int read(ByteBuffer report, int timeout) {
		int size = SDL_hid_read_timeout(device, report, timeout);
		if (size < 0) throw new IllegalStateException("TRUEFORCE read failed.");
		return size;
	}

	@Override public void close() { SDL_hid_close(device); }
}
