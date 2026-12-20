package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import javax.swing.Icon;

/** Shared by editor dialogs, file pickers and floating runtime windows. */
public final class NeoWindowChrome {
	public static final int HEADER = 46;
	public static final int FOOTER = 54;
	public static final int ARC = 36;
	public static final int BUTTON = 28;
	public static final Color TEXT = new Color(0xEDEDF0);
	public static final Color MUTED = new Color(0x8C8C96);
	public static final Color DIM = new Color(0x62626C);
	public static final Color HAIRLINE = new Color(255, 255, 255, 34);
	public static final Color DIVIDER = new Color(255, 255, 255, 18);

	private NeoWindowChrome() {}

	/** The caller reserves space on the right for its window controls. */
	public static int header(Graphics2D g, int width, int height, int rightInset, String title, String subtitle,
			Icon icon, Color accent, Font font) {
		int cy = height / 2;
		int x = 18;
		if (icon != null) {
			g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 36));
			g.fillRoundRect(14, cy - 12, 24, 24, 14, 14);
			icon.paintIcon(null, g, 26 - icon.getIconWidth() / 2, cy - icon.getIconHeight() / 2);
			x = 48;
		}
		g.setFont(font.deriveFont(Font.BOLD, 13f));
		g.setColor(TEXT);
		int end = width - rightInset;
		int next = drawText(g, title, x, cy, end) + 10;
		if (subtitle != null && !subtitle.isBlank() && end - next >= 40) {
			g.setFont(font.deriveFont(Font.PLAIN, 11.5f));
			g.setColor(DIM);
			drawText(g, subtitle, next, cy, end);
		}
		g.setColor(HAIRLINE);
		g.fillRect(1, height - 1, width - 2, 1);
		return x;
	}

	private static int drawText(Graphics2D g, String text, int x, int cy, int end) {
		if (text == null || end <= x)
			return x;
		FontMetrics fm = g.getFontMetrics();
		if (fm.stringWidth(text) > end - x) {
			int room = end - x - fm.stringWidth("...");
			if (room < 0)
				return end;
			int i = 0;
			while (i < text.length()) {
				int cp = text.codePointAt(i);
				room -= fm.charWidth(cp);
				if (room < 0)
					break;
				i += Character.charCount(cp);
			}
			text = text.substring(0, i) + "...";
		}
		java.awt.Shape clip = g.getClip();
		g.clipRect(x, 0, end - x, 2 * cy);
		g.drawString(text, x, cy + (fm.getAscent() - fm.getDescent()) / 2f);
		g.setClip(clip);
		return x + fm.stringWidth(text);
	}

	public static void control(Graphics2D g, Rectangle2D rect, float hover, boolean close) {
		double cx = rect.getCenterX(), cy = rect.getCenterY();
		double size = Math.min(rect.getWidth(), rect.getHeight());
		g.setColor(new Color(255, 255, 255, Math.round(10 + 21 * hover)));
		g.fill(new Ellipse2D.Double(cx - size / 2, cy - size / 2, size, size));
		g.setColor(new Color(Math.round(140 + 115 * hover), Math.round(140 + 115 * hover),
				Math.round(150 + 105 * hover)));
		g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		if (close) {
			double d = 4.2 + 0.4 * hover;
			g.draw(new Line2D.Double(cx - d, cy - d, cx + d, cy + d));
			g.draw(new Line2D.Double(cx - d, cy + d, cx + d, cy - d));
		}
	}
}
