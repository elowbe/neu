package com.jinteractive.input;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** One immutable reading. Slots start at 1, raw control indices at 0. */
public record Controller(int slot, int id, String name, String type, int vendor, int product,
		int axisCount, int buttonCount, int hatCount, Map<String, Double> axes, Set<String> buttons,
		boolean canRumble, boolean canForceFeedback, boolean canTrueForce, String feedbackMode, String feedbackError) {
	// SDL_GamepadAxis and SDL_GamepadButton order. Face buttons name physical positions.
	static final List<String> AXES = List.of("leftx", "lefty", "rightx", "righty", "lt", "rt");
	static final List<String> BUTTONS = List.of("south", "east", "west", "north", "back", "guide", "start",
			"ls", "rs", "lb", "rb", "dpadup", "dpaddown", "dpadleft", "dpadright", "misc1",
			"rightpaddle1", "leftpaddle1", "rightpaddle2", "leftpaddle2", "touchpad",
			"misc2", "misc3", "misc4", "misc5", "misc6");
	static final List<String> DIRECTIONS = List.of("up", "right", "down", "left");
	private static final Pattern RAW_BUTTON = Pattern.compile("button[0-9]+|hat[0-9]+(up|down|left|right)");
	private static final Pattern RAW_AXIS = Pattern.compile("axis[0-9]+");

	public Controller {
		axes = Map.copyOf(axes);
		buttons = Set.copyOf(buttons);
	}

	public Controller(int slot, int id, String name, String type, int vendor, int product,
			int axisCount, int buttonCount, int hatCount, Map<String, Double> axes, Set<String> buttons, boolean canRumble) {
		this(slot, id, name, type, vendor, product, axisCount, buttonCount, hatCount, axes, buttons,
				canRumble, false, false, "off", "");
	}

	static Controller absent(int slot) {
		return new Controller(slot, 0, "", "none", 0, 0, 0, 0, 0, Map.of(), Set.of(), false);
	}

	public boolean connected() {
		return id != 0;
	}

	/** A canvas-local controller for replay and automated checks. No OS events or device handles. */
	public static Controller virtual(int slot, String type, Map<String, ? extends Number> axes, List<String> buttons) {
		if (slot < 1 || !Set.of("gamepad", "wheel", "pedals", "joystick").contains(type))
			throw new IllegalArgumentException("Choose a positive slot and a gamepad, wheel, pedals or joystick.");
		Map<String, Double> values = new HashMap<>();
		Set<String> held = new HashSet<>();
		int axisCount = 0, buttonCount = 0, hatCount = 0;
		for (var axis : axes.entrySet()) {
			String key = control(axis.getKey());
			double value = axis.getValue().doubleValue();
			int min = isPedal(key) || key.equals("lt") || key.equals("rt") ? 0 : -1;
			if (!isAxis(key) || !(value >= min && value <= 1) || values.put(key, value) != null)
				throw new IllegalArgumentException("Invalid or duplicate controller axis: " + axis);
			if (key.startsWith("axis")) axisCount = Math.max(axisCount, indexAfter(key, 4));
		}
		for (String button : buttons) {
			String key = control(button);
			if (!isButton(key) || !held.add(key))
				throw new IllegalArgumentException("Invalid or duplicate controller button: " + button);
			if (key.startsWith("button")) buttonCount = Math.max(buttonCount, indexAfter(key, 6));
			if (key.startsWith("hat")) hatCount = Math.max(hatCount, indexAfter(key, 3));
		}
		return new Controller(slot, -slot, "Virtual " + type, type, 0, 0, axisCount, buttonCount, hatCount,
				values, held, false);
	}

	private static int indexAfter(String key, int start) {
		int end = start;
		while (end < key.length() && Character.isDigit(key.charAt(end))) end++;
		return Math.addExact(1, Integer.parseInt(key, start, end, 10));
	}

	public static String control(String name) {
		String key = name.trim().toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
		// A negative raw index is invalid. Never silently bind it to a different control.
		if (!key.startsWith("axis") && !key.startsWith("button") && !key.startsWith("hat"))
			key = key.replace("-", "");
		return switch (key) {
			case "a", "cross" -> "south";
			case "b", "circle" -> "east";
			case "x", "square" -> "west";
			case "y", "triangle" -> "north";
			case "select", "view", "share" -> "back";
			case "options", "menu" -> "start";
			case "leftshoulder", "l1" -> "lb";
			case "rightshoulder", "r1" -> "rb";
			case "lefttrigger", "l2" -> "lt";
			case "righttrigger", "r2" -> "rt";
			case "leftstick", "l3" -> "ls";
			case "rightstick", "r3" -> "rs";
			case "lx", "leftstickx" -> "leftx";
			case "ly", "leftsticky" -> "lefty";
			case "rx", "rightstickx" -> "rightx";
			case "ry", "rightsticky" -> "righty";
			case "steer", "wheel" -> "steering";
			case "gas", "accelerator" -> "throttle";
			default -> key;
		};
	}

	static boolean isAxis(String key) {
		return AXES.contains(key) || key.equals("steering") || isPedal(key) || RAW_AXIS.matcher(key).matches();
	}

	static boolean isPedal(String key) {
		return key.equals("throttle") || key.equals("brake") || key.equals("clutch");
	}

	static boolean isButton(String key) {
		return BUTTONS.contains(key) || RAW_BUTTON.matcher(key).matches();
	}

	/** Values before dead zones. Missing controls read as neutral, including disconnected pedals. */
	public double axis(String name) {
		return axes.getOrDefault(control(name), 0d);
	}

	public boolean button(String name) {
		return buttons.contains(control(name));
	}

	/** Synthetic controllers never address a physical device. */
	public boolean rumble(double low, double high, int milliseconds) {
		return canRumble && Controllers.rumble(id, low, high, milliseconds);
	}
}
