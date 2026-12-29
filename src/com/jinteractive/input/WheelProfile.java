package com.jinteractive.input;

import java.util.Map;

/** Starting layouts. Drivers can expose other orders, so every raw axis remains bindable. */
final class WheelProfile {
	private final int steering, throttle, brake, clutch;
	private final boolean combined;
	private final double[] rest = new double[3];

	private WheelProfile(int steering, int throttle, int brake, int clutch, boolean combined) {
		this.steering = steering;
		this.throttle = throttle;
		this.brake = brake;
		this.clutch = clutch;
		this.combined = combined;
	}

	String type() { return steering < 0 ? "pedals" : "wheel"; }

	static WheelProfile detect(String name, int vendor, int product, int axes, boolean wheel) {
		boolean logitech = vendor == 0x046d || name.contains("logitech");
		boolean lg4ff = logitech && (product == 0xc24f || product == 0xc299 || product == 0xc29b
				|| name.matches(".*\\bg(25|27|29)\\b.*"));
		boolean racing = logitech && (lg4ff || name.matches(".*\\bg(920|923)\\b.*") ||
				switch (product) {
					case 0xc260, 0xc261, 0xc262, 0xc266, 0xc267, 0xc268, 0xc269, 0xc26d, 0xc26e, 0xc272, 0xc276,
							0xc294, 0xc295, 0xc298, 0xc29a, 0xca03 -> true;
					default -> false;
				});
		if (!wheel && !racing && !name.contains("wheel") && !name.contains("driving force")) {
			return name.contains("pedal") ? new WheelProfile(-1, 0, 1, 2, false) : null;
		}
		// SDL's LG4FF driver maps clutch to LEFTY, accelerator to RIGHTX and brake to RIGHTY.
		if (lg4ff && axes >= 4) return new WheelProfile(0, 2, 3, 1, false);
		return new WheelProfile(0, 1, 2, 3, axes == 2);
	}

	void apply(Map<String, Double> axes) {
		if (steering >= 0) axes.put("steering", axes.getOrDefault("axis" + steering, 0d));
		if (combined) {
			double pedals = axes.getOrDefault("axis" + throttle, 0d);
			axes.put("throttle", Math.max(0, -pedals));
			axes.put("brake", Math.max(0, pedals));
		} else {
			pedal(axes, "throttle", throttle, 0);
			pedal(axes, "brake", brake, 1);
			pedal(axes, "clutch", clutch, 2);
		}
	}

	private void pedal(Map<String, Double> axes, String key, int axis, int index) {
		Double value = axes.get("axis" + axis);
		if (value == null) return;
		// Some drivers report a centred, uninitialized pedal until its first movement.
		// Infer polarity once from the resting end and never flip it mid-press.
		if (rest[index] == 0 && Math.abs(value) > .75) rest[index] = Math.signum(value);
		axes.put(key, rest[index] == 0 ? 0 : (1 - value * rest[index]) * .5);
	}
}
