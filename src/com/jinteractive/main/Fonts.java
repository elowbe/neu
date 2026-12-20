package com.jinteractive.main;

import java.awt.Font;

public final class Fonts {
	public static Font FONT_TINY;

	public static Font FONT_SMALL;
	public static Font FONT_SMALL_BOLD;
	public static Font FONT_SMALL_ITALIC;
	public static Font FONT_SMALL_BOLD_ITALIC;
	public static Font FONT_MEDIUM;

	public static Font FONT;
	public static Font FONT_BOLD;
	public static Font FONT_ITALIC;
	public static Font FONT_BOLD_ITALIC;
	public static Font FONT_LARGE;
	public static Font FONT_HUGE;
	public static Font FONT_CAPTION;

	static {
		setBaseFont(new Font("Space Mono Regular", Font.PLAIN, 16));
	}

	/** Rebuilds the shared typography scale from an application-selected face. */
	public static synchronized void setBaseFont(Font baseFont) {
		Font base = baseFont == null ? new Font(Font.MONOSPACED, Font.PLAIN, 16) : baseFont;
		FONT_TINY = base.deriveFont(Font.PLAIN, 6f);
		FONT_SMALL = base.deriveFont(Font.PLAIN, 14f);
		FONT_SMALL_BOLD = base.deriveFont(Font.BOLD, 14f);
		FONT_SMALL_ITALIC = base.deriveFont(Font.ITALIC, 14f);
		FONT_SMALL_BOLD_ITALIC = base.deriveFont(Font.BOLD | Font.ITALIC, 14f);
		FONT_MEDIUM = base.deriveFont(Font.PLAIN, 14f);
		FONT = base.deriveFont(Font.PLAIN, 16f);
		FONT_BOLD = base.deriveFont(Font.BOLD, 16f);
		FONT_ITALIC = base.deriveFont(Font.ITALIC, 16f);
		FONT_BOLD_ITALIC = base.deriveFont(Font.BOLD | Font.ITALIC, 16f);
		FONT_LARGE = base.deriveFont(Font.PLAIN, 18f);
		FONT_HUGE = base.deriveFont(Font.PLAIN, 25f);
		FONT_CAPTION = base.deriveFont(Font.PLAIN, 35f);
	}

	private Fonts() {
		// Private constructor to prevent instantiation
	}
}
