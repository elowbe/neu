package com.jinteractive.main;

public enum ButtonType {
	LEFT, RIGHT, MIDDLE, BACK, FORWARD, 
	CTRL_LEFT, CTRL_RIGHT, CTRL_MIDDLE, CTRL_BACK, CTRL_FORWARD,
	SHIFT_CTRL_LEFT, SHIFT_CTRL_RIGHT, SHIFT_CTRL_MIDDLE, SHIFT_CTRL_BACK, SHIFT_CTRL_FORWARD,
	SHIFT_LEFT, SHIFT_RIGHT, SHIFT_MIDDLE, SHIFT_BACK, SHIFT_FORWARD,
	ALT_LEFT, ALT_RIGHT, ALT_MIDDLE, ALT_BACK, ALT_FORWARD, 
	ALT_CTRL_LEFT, ALT_CTRL_RIGHT, ALT_CTRL_MIDDLE, ALT_CTRL_BACK, ALT_CTRL_FORWARD,
	ALT_SHIFT_CTRL_LEFT, ALT_SHIFT_CTRL_RIGHT, ALT_SHIFT_CTRL_MIDDLE, ALT_SHIFT_CTRL_BACK, ALT_SHIFT_CTRL_FORWARD,
	ALT_SHIFT_LEFT, ALT_SHIFT_RIGHT, ALT_SHIFT_MIDDLE, ALT_SHIFT_BACK, ALT_SHIFT_FORWARD;

	/**
	 * The physical button without its modifier keys: {@code SHIFT_LEFT} and {@code ALT_CTRL_LEFT} are both
	 * {@code LEFT}. Presses carry modifiers but releases never do, so anything that pairs a press with its
	 * release (held-button sets, drag tracking) should key on this.
	 */
	public ButtonType base() {
		String name = name();
		if (name.endsWith("LEFT")) {
			return LEFT;
		}
		if (name.endsWith("RIGHT")) {
			return RIGHT;
		}
		if (name.endsWith("MIDDLE")) {
			return MIDDLE;
		}
		if (name.endsWith("BACK")) {
			return BACK;
		}
		return FORWARD;
	}
}