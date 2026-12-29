package com.jinteractive.input;

import java.util.Map;
import java.util.Set;

/** Per-frame steering and optional TRUEFORCE texture. Controls are normalized except for frequency (Hz). */
public record WheelFeedback(double torque, double spring, double damper, double gain, boolean invert,
		boolean trueForce, double frequency, double vibration, double road) {
	private static final Set<String> OPTIONS = Set.of("torque", "spring", "damper", "gain", "invert",
			"trueForce", "frequency", "vibration", "road");

	public WheelFeedback {
		torque = limit(torque, -1, 1);
		spring = limit(spring, 0, 1);
		damper = limit(damper, 0, 1);
		gain = limit(gain, 0, 0.5);
		frequency = limit(frequency, 0, 500);
		vibration = limit(vibration, 0, 1);
		road = limit(road, 0, 1);
	}

	private static double limit(double value, double min, double max) {
		if (!Double.isFinite(value)) throw new IllegalArgumentException("Wheel feedback requires finite numbers.");
		return Math.clamp(value, min, max);
	}

	static WheelFeedback from(Map<String, ?> options) {
		for (String key : options.keySet()) {
			if (!OPTIONS.contains(key)) throw new IllegalArgumentException("Unknown wheel feedback option: " + key);
		}
		return new WheelFeedback(number(options, "torque", 0), number(options, "spring", 0),
				number(options, "damper", 0), number(options, "gain", .15), flag(options, "invert"),
				flag(options, "trueForce"), number(options, "frequency", 80), number(options, "vibration", 0),
				number(options, "road", 0));
	}

	private static double number(Map<String, ?> options, String key, double fallback) {
		if (!options.containsKey(key)) return fallback;
		if (options.get(key) instanceof Number number) return number.doubleValue();
		throw new IllegalArgumentException(key + " needs a number.");
	}

	private static boolean flag(Map<String, ?> options, String key) {
		if (!options.containsKey(key)) return false;
		if (options.get(key) instanceof Boolean value) return value;
		throw new IllegalArgumentException(key + " needs a boolean.");
	}

	boolean silent() {
		return gain == 0 || torque == 0 && spring == 0 && damper == 0
				&& (!trueForce || road == 0 && (vibration == 0 || frequency == 0));
	}
}
