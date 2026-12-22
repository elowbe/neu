package com.jinteractive.input;

import static org.lwjgl.sdl.SDLHIDAPI.*;
import static org.lwjgl.system.MemoryUtil.memGetAddress;

import java.nio.ByteBuffer;

import org.lwjgl.sdl.SDL_hid_device_info;
import org.lwjgl.system.Platform;

/** The G920 uses HID++ on the joystick interface, independently of SDL's haptic backend. */
final class G920Hid implements G920Effect.Port {
	private static final int VENDOR = 0x046d, PRODUCT = 0xc262;
	private final long device;

	static boolean supported(int vendor, int product) {
		return Platform.get() == Platform.MACOSX && vendor == VENDOR && product == PRODUCT;
	}

	private static String path(SDL_hid_device_info info) {
		if (info == null || Short.toUnsignedInt(info.vendor_id()) != VENDOR
				|| Short.toUnsignedInt(info.product_id()) != PRODUCT || info.bus_type() != SDL_HID_API_BUS_USB
				|| info.usage_page() != 1 || info.usage() != 4 || info.interface_number() != 0
				|| memGetAddress(info.address() + SDL_hid_device_info.PATH) == 0) return null;
		return info.pathString();
	}

	// macOS SDL joystick handles can lack both serial number and path. Never guess between two wheels.
	static String find() {
		var head = SDL_hid_enumerate((short) VENDOR, (short) PRODUCT);
		if (head == null) return null;
		try {
			if (memGetAddress(head.address() + SDL_hid_device_info.NEXT) != 0) return null;
			return path(head);
		} finally {
			SDL_hid_free_enumeration(head);
		}
	}

	G920Hid(String expected) {
		if (!expected.equals(find())) throw new IllegalStateException("G920 disconnected or ambiguous.");
		device = SDL_hid_open_path(expected);
		if (device == 0) throw new IllegalStateException("Cannot open the G920 USB interface.");
		try {
			if (!expected.equals(path(SDL_hid_get_device_info(device))))
				throw new IllegalStateException("G920 changed during connection.");
		} catch (RuntimeException | LinkageError failure) {
			close();
			throw failure;
		}
	}

	@Override public void write(ByteBuffer packet) {
		if (SDL_hid_write(device, packet) != packet.remaining())
			throw new IllegalStateException("G920 USB write failed.");
	}

	@Override public int read(ByteBuffer packet, int timeout) {
		int count = SDL_hid_read_timeout(device, packet, timeout);
		if (count < 0) throw new IllegalStateException("G920 USB read failed.");
		return count;
	}

	@Override public void close() { SDL_hid_close(device); }
}
