package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;

/** Shared palette for the modern black-and-pink JInteractive controls. */
public final class NeoTheme {
	public static final Color BACKGROUND = Color.BLACK;
	public static final Color PANEL = new Color(0x080808);
	public static final Color PANEL_HOVER = new Color(0x121212);
	public static final Color BORDER = new Color(0x303030);
	public static final Color TEXT = Color.WHITE;
	public static final Color MUTED = new Color(0xA8A8A8);
	public static final Color DIM = new Color(0x686868);
	public static final Color ACCENT = new Color(0xFF3277);
	public static final Color ACCENT_HOVER = new Color(0xFF5C94);
	public static final Color SELECTION = new Color(0x66FF3277, true);
	public static final Color SELECTED_PANEL = new Color(0x33FF3277, true);

	/** Height of single-line controls: inputs, selects, buttons, and sliders. */
	public static final int CONTROL_HEIGHT = 38;
	/** Corner arc shared by every control box. */
	public static final int RADIUS = 16;
	/** Horizontal inset of text inside a control box. */
	public static final int PADDING = 8;
	public static final BasicStroke BORDER_STROKE = new BasicStroke(2);

	private NeoTheme() {
	}
}
