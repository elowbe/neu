package com.jinteractive.input;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Logitech interface 2, report 1. See the public wire format in
 * https://github.com/mescon/logitech-trueforce-linux-driver/blob/master/docs/TRUEFORCE_PROTOCOL.md
 * The base torque and the audio window are independent and both use offset binary.
 */
final class TrueForceReports {
	static final int SIZE = 64;
	private static final int CENTER = 0x8000;
	private final ByteBuffer report = ByteBuffer.allocateDirect(SIZE).order(ByteOrder.LITTLE_ENDIAN);
	private final int[] history = new int[13];
	private int sequence, noise = 0x9e3779b9;
	private double phase, filteredNoise;

	TrueForceReports() {
		Arrays.fill(history, CENTER);
	}

	ByteBuffer command(int type) {
		for (int i = 0; i < SIZE; i += 8) report.putLong(i, 0);
		return report.put(0, (byte) 1).put(4, (byte) type).put(5, (byte) ++sequence);
	}

	ByteBuffer neutral() {
		return command(1).putInt(6, pair(0));
	}

	/** Two setup passes, each with a fresh sequence counter. Do not overwrite the user's steering range. */
	ByteBuffer setup(int step) {
		if (step == 1) sequence = 0;
		if (step >= 1 && step <= 48) {
			// Query 0, 0x30, 1..0x1d, 0x2b..0x2f, 0x31..0x3c.
			int parameter;
			if (step == 1) parameter = 0;
			else if (step == 2) parameter = 0x30;
			else if (step <= 31) parameter = step - 2;
			else if (step <= 36) parameter = step - 32 + 0x2b;
			else parameter = step - 37 + 0x31;
			return command(5).put(6, (byte) parameter);
		}
		return switch (step) {
			// Replace the optional range write at step 50 with a neutral frame.
			case 49, 50, 51, 53, 55, 57, 59, 61, 63, 65 -> neutral();
			case 52 -> command(7);
			case 54, 56, 58, 62, 64, 66 -> {
				int slot = step <= 58 ? (step - 52) / 2 : (step - 54) / 2;
				yield command(6).put(6, (byte) 1).put(7, (byte) slot).put(8, (byte) (slot > 3 ? 1 : 0));
			}
			case 60 -> command(9).putShort(6, (short) 0x0202).putFloat(8, 1).putFloat(12, 350);
			case 67 -> command(4);
			case 68 -> command(3);
			default -> throw new IllegalArgumentException("Invalid TRUEFORCE setup step.");
		};
	}

	/** Four fresh 4 kHz samples per millisecond, with a bounded catch-up for scheduling jitter. */
	ByteBuffer stream(double torque, WheelFeedback settings, int count) {
		ByteBuffer data = command(1).putInt(6, pair(torque));
		if (settings.road() == 0 && (settings.vibration() == 0 || settings.frequency() == 0)) {
			Arrays.fill(history, CENTER);
			return data;
		}
		int keep = history.length - count;
		System.arraycopy(history, count, history, 0, keep);
		for (int i = keep; i < history.length; i++) {
			phase += settings.frequency() / 4000;
			phase -= Math.floor(phase);
			// Low-pass road noise and a continuous engine tone. Leave headroom for steering.
			noise = noise * 1664525 + 1013904223;
			filteredNoise += (noise / 2147483648d - filteredNoise) * .35;
			double tone = settings.frequency() == 0 ? 0 : Math.sin(phase * 2 * Math.PI) * settings.vibration();
			double texture = Math.clamp(tone + filteredNoise * settings.road(), -1, 1);
			history[i] = encode(texture * settings.gain() * .2);
		}
		data.put(10, (byte) count).put(11, (byte) history.length);
		for (int i = 0; i < history.length; i++) data.putInt(12 + i * 4, history[i] * 0x10001);
		return data;
	}

	private static int pair(double value) { return encode(value) * 0x10001; }

	private static int encode(double value) {
		return CENTER + (int) Math.round(Math.clamp(value, -1, 1) * 32767);
	}
}
