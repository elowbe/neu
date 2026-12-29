package com.jinteractive.input;

import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A reusable action such as "-key:A|key:D|leftX|steering". */
public final class InputBinding {
	private record Part(int key, String control, int sign, double rest, double full) {
		double value(Controller device, double deadzone) {
			Double raw = device.axes().get(control);
			if (raw == null) return device.buttons().contains(control) ? sign : 0;
			double x = raw;
			if (rest != full) x = Math.clamp((x - rest) / (full - rest), 0, 1);
			double zone = deadzone;
			if (zone < 0) {
				zone = switch (control) {
					case "leftx", "lefty", "rightx", "righty" -> .15;
					case "steering", "lt", "rt", "throttle", "brake", "clutch" -> .02;
					default -> 0;
				};
			}
			return sign * Math.copySign(Math.max(0, Math.abs(x) - zone) / (1 - zone), x);
		}
	}

	private static final Map<String, InputBinding> CACHE = new LinkedHashMap<>();
	private final List<Part> parts;

	private InputBinding(String text) {
		parts = new ArrayList<>();
		for (String alternative : text.split("\\|", -1)) {
			String token = alternative.trim();
			int sign = token.startsWith("-") ? -1 : 1;
			if (sign < 0) token = token.substring(1).trim();
			if (token.regionMatches(true, 0, "key:", 0, 4)) {
				parts.add(new Part(keyCode(token.substring(4)), "", sign, 0, 0));
				continue;
			}
			double rest = 0, full = 0;
			int bracket = token.indexOf('[');
			if (bracket >= 0 && token.endsWith("]")) {
				String[] pair = token.substring(bracket + 1, token.length() - 1).split(",", -1);
				if (pair.length != 2 || !Double.isFinite(rest = Double.parseDouble(pair[0]))
						|| !Double.isFinite(full = Double.parseDouble(pair[1])) || rest == full) {
					throw new IllegalArgumentException("Use [rest,full] with two distinct axis readings.");
				}
				token = token.substring(0, bracket);
			}
			String control = Controller.control(token);
			if (!Controller.isAxis(control) && (rest != full || !Controller.isButton(control))) {
				throw new IllegalArgumentException("Unknown control '" + token + "'. Use key:SPACE, south, leftX, axis0 or button0.");
			}
			parts.add(new Part(0, control, sign, rest, full));
		}
	}

	public static synchronized InputBinding parse(String text) {
		InputBinding binding = CACHE.get(text);
		if (binding == null) {
			binding = new InputBinding(text);
			if (CACHE.size() >= 256) CACHE.remove(CACHE.keySet().iterator().next());
			CACHE.put(text, binding);
		}
		return binding;
	}

	public static int keyCode(String key) {
		String name = key.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
		if (name.startsWith("VK_")) name = name.substring(3);
		name = switch (name) {
			case "CTRL" -> "CONTROL";
			case "CMD", "COMMAND" -> "META";
			case "ESC" -> "ESCAPE";
			case "RETURN" -> "ENTER";
			default -> name;
		};
		try {
			int code = KeyEvent.class.getField("VK_" + name).getInt(null);
			if (code != KeyEvent.VK_UNDEFINED) return code;
		} catch (ReflectiveOperationException ignored) {
			// Report the user's key name instead of a reflection failure.
		}
		throw new IllegalArgumentException("Unknown keyboard key '" + key + "'. Use a KeyEvent name, e.g. W, LEFT, SPACE.");
	}

	double value(GameInput.State state, int slot, double deadzone) {
		double positive = 0, negative = 0;
		for (Part part : parts) {
			if (part.key != 0) {
				if (state.keys().contains(part.key)) {
					if (part.sign > 0) positive = 1;
					else negative = -1;
				}
			} else {
				for (Controller device : state.controllers()) {
					if (slot != 0 && slot != device.slot()) continue;
					double value = part.value(device, deadzone);
					positive = Math.max(positive, value);
					negative = Math.min(negative, value);
				}
			}
		}
		// Alternate bindings in one direction do not stack. Opposing directions cancel.
		return positive + negative;
	}
}
