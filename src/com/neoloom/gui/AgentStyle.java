package com.neoloom.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;

/** Agent surfaces stay black. Borders carry hover and focus, including inside nested logs. */
final class AgentStyle {
	private AgentStyle() {
	}

	static final Color BORDER = new Color(0x303034);
	static final Color ACCENT_BORDER = NeuUI.mix(BORDER, NeuUI.accent(), 0.32f);
	static final Color HOVER_BORDER = NeuUI.mix(BORDER, NeuUI.accent(), 0.75f);
	static final Color ACCENT_TEXT = NeuUI.mix(NeuUI.accent(), NeuUI.TEXT, 0.30f);
	private static final BasicStroke HAIRLINE = new BasicStroke(1f);

	static void surface(Graphics2D g, Rectangle bounds, int arc, Color border) {
		Stroke stroke = g.getStroke();
		g.setColor(NeuUI.PANEL);
		g.fill(NeuUI.round(bounds, arc));
		g.setStroke(HAIRLINE);
		g.setColor(border);
		g.draw(NeuUI.outline(bounds, arc));
		g.setStroke(stroke);
	}

	static void card(Graphics2D g, Rectangle bounds, boolean hover) {
		surface(g, bounds, 14, hover ? HOVER_BORDER : BORDER);
	}

	static void popup(Graphics2D g, Rectangle bounds) {
		NeuUI.shadow(g, bounds.x, bounds.y, bounds.width, bounds.height, NeuUI.CARD_ARC);
		surface(g, bounds, NeuUI.CARD_ARC, BORDER);
	}
}
