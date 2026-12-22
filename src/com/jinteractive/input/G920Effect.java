package com.jinteractive.input;

import java.nio.ByteBuffer;

/**
 * HID++ 2.0 feature 0x8123. Command layout follows hid-logitech-hidpp.c in Linux.
 * Play only one finite effect at a time. Never reset the wheel or change its gain or rotation range.
 */
final class G920Effect implements WheelOutput.Driver {
	interface Port extends AutoCloseable {
		void write(ByteBuffer packet);
		int read(ByteBuffer packet, int timeout);
		@Override void close();
	}

	private static final int UPLOAD = 0x20, STATE = 0x30, DESTROY = 0x40;
	private static final int PLAY = 2, STOP = 1;
	private final Port port;
	private final ByteBuffer packet = ByteBuffer.allocateDirect(64), reply = ByteBuffer.allocateDirect(64);
	private int feature, sequence;
	private final int capacity;
	private int constantSlot, springSlot, activeSlot;
	private boolean closed;
	private double springLimit;
	private long lastSpring;

	G920Effect(Port port) {
		this.port = port;
		try {
			feature = command(0, 0x81, 0x23);
			if (feature == 0 || feature >= 0xfe) throw new IllegalStateException("G920 force feedback unavailable.");
			capacity = command(0) - 1; // One firmware-reserved slot.
			if (capacity <= 0) throw new IllegalStateException("G920 has no effect slots.");
		} catch (RuntimeException | LinkageError failure) {
			port.close();
			throw failure;
		}
	}

	@Override public String mode() { return "g920"; }

	private int command(int function, int... params) {
		// The low nibble identifies our request. Ignore input, notifications and replies to other clients.
		sequence = sequence % 15 + 1;
		byte op = (byte) (function | sequence);
		boolean extended = params.length > 16;
		packet.clear().limit(extended ? 64 : 20).put((byte) (extended ? 0x12 : 0x11)).put((byte) 0xff).put((byte) feature).put(op);
		for (int param : params) packet.put((byte) param);
		while (packet.hasRemaining()) packet.put((byte) 0);
		port.write(packet.flip());
		long end = System.nanoTime() + 25_000_000L;
		do {
			int n = port.read(reply.clear(), 3);
			if (!((n == 64 && reply.get(0) == 0x12) || (n == 20 && reply.get(0) == 0x11))
					|| reply.get(1) != (byte) 0xff) continue;
			if (reply.get(2) == (byte) 0xff && reply.get(3) == (byte) feature && reply.get(4) == op)
				throw new IllegalStateException("G920 rejected command " + function + " (error " + (reply.get(5) & 255) + ").");
			if (reply.get(2) == (byte) feature && reply.get(3) == op) return reply.get(4) & 255;
		} while (System.nanoTime() - end < 0);
		throw new IllegalStateException("G920 command timed out.");
	}

	// G920 firmware fixes the type at allocation. Reprogramming a constant slot as a
	// spring makes it interpret the negative-side saturation as a constant left pull.
	private int selectSlot(boolean spring) {
		int slot = spring ? springSlot : constantSlot;
		if (slot == 0) {
			// Reserve the correct type with zero force. Keep it until close to avoid engaging
			// the default hardware spring between the two effects.
			int[] params = new int[spring ? 18 : 14];
			params[1] = spring ? 6 : 0;
			params[3] = 40;
			slot = command(UPLOAD, params);
			if (slot == 0 || slot > capacity || slot == constantSlot || slot == springSlot)
				throw new IllegalStateException("G920 returned an invalid effect slot.");
			if (spring) springSlot = slot;
			else constantSlot = slot;
		}
		if (activeSlot != 0 && activeSlot != slot) {
			if (command(STATE, activeSlot, STOP) != activeSlot || reply.get(5) != STOP)
				throw new IllegalStateException("G920 did not stop the previous effect.");
			activeSlot = 0;
		}
		return slot;
	}

	@Override public void update(double torque, WheelFeedback settings, long deadline) {
		if (closed) throw new IllegalStateException("G920 effect closed.");
		if (System.nanoTime() - deadline >= 0) return;
		boolean spring = settings != null && settings.spring() > 0 && settings.torque() == 0
				&& settings.damper() == 0 && !settings.invert();
		int slot = selectSlot(spring);
		long remaining = deadline - System.nanoTime();
		if (remaining < 2_000_000L) return; // Duration zero means indefinite on this device.
		int ms = (int) Math.min(100, remaining / 1_000_000L);
		int assigned;
		if (spring) {
			// Let the wheel close the position loop. Symmetric positive slopes restore to zero.
			long now = System.nanoTime();
			double dt = lastSpring == 0 ? .008 : Math.clamp((now - lastSpring) * 1e-9, 0, .05);
			lastSpring = now;
			springLimit = Math.min(settings.gain() * settings.spring(), springLimit + dt * 3);
			int limit = (int) Math.round(springLimit * Short.MAX_VALUE);
			int slope = (int) Math.round(settings.spring() * Short.MAX_VALUE);
			assigned = command(UPLOAD, slot, 6, 0, ms, 0, 0, limit >> 8, limit, slope >> 8, slope,
					0, 0, 0, 0, slope >> 8, slope, limit >> 8, limit);
		} else {
			lastSpring = 0;
			springLimit = 0;
			// Positive HID++ constant force turns toward negative SDL steering positions.
			int level = (int) Math.round(-Math.clamp(torque, -.5, .5) * Short.MAX_VALUE);
			assigned = command(UPLOAD, slot, 0, 0, ms, 0, 0, level >> 8, level);
		}
		if (assigned != slot)
			throw new IllegalStateException("G920 returned an invalid effect slot.");
		// Firmware accepts START on creation but can ignore it on an existing stopped slot.
		// Explicit playback also gives us the actual effect state, not just an upload receipt.
		if (System.nanoTime() - deadline >= 0) return;
		activeSlot = slot;
		if (command(STATE, slot, PLAY) != slot || reply.get(5) != PLAY)
			throw new IllegalStateException("G920 did not start the steering effect.");
	}

	@Override public void close() {
		if (closed) return;
		closed = true;
		try {
			// A disconnect must not prevent cleanup of the remaining controllers.
			if (activeSlot != 0) {
				try { command(STATE, activeSlot, STOP); } catch (RuntimeException ignored) {}
			}
			for (int slot : new int[] {constantSlot, springSlot}) {
				if (slot == 0) continue;
				try { command(DESTROY, slot); } catch (RuntimeException ignored) {}
			}
		} finally {
			port.close();
		}
	}
}
