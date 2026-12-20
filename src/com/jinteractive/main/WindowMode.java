package com.jinteractive.main;

import java.util.Locale;

/**
 * How a top-level window occupies the screen.
 *
 * <ul>
 * <li>{@link #WINDOWED}: a normal window.</li>
 * <li>{@link #MAXIMIZED}: fills the screen's work area, keeping its title bar
 * (and the taskbar/dock/menu bar stay visible).</li>
 * <li>{@link #BORDERLESS}: an undecorated window covering the whole screen.
 * Switching apps is instant; the desktop keeps its resolution.</li>
 * <li>{@link #EXCLUSIVE}: full-screen exclusive mode
 * ({@link java.awt.GraphicsDevice#setFullScreenWindow}). On Windows this is true
 * exclusive mode (the window minimizes when it loses focus); on macOS and Linux
 * the platform presents it as a borderless full-screen window.</li>
 * </ul>
 */
public enum WindowMode {
	WINDOWED, MAXIMIZED, BORDERLESS, EXCLUSIVE;

	public boolean isFullscreen() {
		return this == BORDERLESS || this == EXCLUSIVE;
	}

	/** The lower-case name used in node options and scripts. */
	public String id() {
		return name().toLowerCase(Locale.ROOT);
	}

	/**
	 * Reads a mode from a node option or script value. Accepts the enum names and
	 * common spellings ("fullscreen", "borderless-fullscreen", "exclusive
	 * fullscreen", "maximised", "normal"), ignoring case, spaces, dashes and
	 * underscores. Returns {@code fallback} for null or unknown values.
	 */
	public static WindowMode parse(Object value, WindowMode fallback) {
		if (value instanceof WindowMode mode) {
			return mode;
		}
		if (value == null) {
			return fallback;
		}
		String key = value.toString().toLowerCase(Locale.ROOT).replaceAll("[\\s_\\-]", "");
		switch (key) {
		case "windowed":
		case "window":
		case "normal":
		case "restored":
			return WINDOWED;
		case "maximized":
		case "maximised":
		case "maximize":
			return MAXIMIZED;
		case "borderless":
		case "borderlessfullscreen":
		case "fullscreenborderless":
		case "fullscreen":
		case "windowedfullscreen":
			return BORDERLESS;
		case "exclusive":
		case "exclusivefullscreen":
		case "fullscreenexclusive":
			return EXCLUSIVE;
		default:
			return fallback;
		}
	}
}
