package com.loom.gui;

import java.awt.Color;

import com.jinteractive.gui.neo.ChatlogDisplay.ChatTheme;

/** Shared visual language for Loom Runtime's UI nodes. */
public final class LoomUiTheme {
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

	private LoomUiTheme() {
	}

	public static ChatTheme chatTheme() {
		ChatTheme theme = new ChatTheme();
		theme.panelBackground = BACKGROUND;
		theme.panelBorder = BORDER;
		theme.panelBorderFocused = ACCENT;
		theme.headerText = ACCENT;
		theme.headerSubtext = MUTED;
		theme.emptyText = DIM;
		theme.userBubble = new Color(0x1C1C1C);
		theme.userText = TEXT;
		theme.assistantBubble = PANEL_HOVER;
		theme.assistantText = TEXT;
		theme.systemBubble = PANEL;
		theme.systemText = MUTED;
		theme.bubbleBorder = BORDER;
		theme.selectedOverlay = SELECTED_PANEL;
		theme.roleLabel = TEXT;
		theme.composerBackground = new Color(0x0E0E0E);
		theme.composerBorder = new Color(0x2C2C2C);
		theme.composerPlaceholder = DIM;
		theme.composerText = TEXT;
		theme.cursor = ACCENT;
		theme.composerSelection = SELECTION;
		theme.sendButton = ACCENT;
		theme.sendButtonHover = ACCENT_HOVER;
		theme.sendButtonDisabled = new Color(0x262626);
		theme.sendIcon = TEXT;
		theme.accent = ACCENT;
		theme.link = ACCENT_HOVER;
		theme.muted = MUTED;
		theme.dim = DIM;
		theme.textSelection = SELECTION;
		theme.avatarBackground = ACCENT;
		return theme;
	}
}
