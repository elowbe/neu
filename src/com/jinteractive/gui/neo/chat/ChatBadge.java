package com.jinteractive.gui.neo.chat;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.RoundRectangle2D;

/** Inline file badge: a type icon plus the file name, used in the composer and in messages. */
public final class ChatBadge {
	private static final int MAX_NAME = 28;

	private ChatBadge() {
	}

	/** File name shown in the badge (shortened in the middle when long). */
	public static String label(String path) {
		String name = ChatMedia.displayName(path);
		if (name.length() <= MAX_NAME) {
			return name;
		}
		int dot = name.lastIndexOf('.');
		String extension = dot > 0 && name.length() - dot <= 8 ? name.substring(dot) : "";
		int keep = MAX_NAME - extension.length() - 1;
		return name.substring(0, Math.max(4, keep)) + "…" + extension;
	}

	public static int icon(String path) {
		switch (ChatMedia.kindOf(path)) {
		case IMAGE:
			return ChatIcons.IMAGE;
		case VIDEO:
			return ChatIcons.VIDEO;
		case AUDIO:
			return ChatIcons.AUDIO;
		case FOLDER:
			return ChatIcons.FOLDER;
		default:
			return ChatIcons.FILE;
		}
	}

	private static float iconSize(FontMetrics fm) {
		return Math.max(10, fm.getAscent() * 0.95f);
	}

	private static float padding(FontMetrics fm) {
		return Math.max(5, fm.getHeight() * 0.32f);
	}

	/** Total advance of the badge including a small outer gap. */
	public static float width(FontMetrics fm, String path) {
		if (fm == null) {
			return 0;
		}
		float pad = padding(fm);
		return pad + iconSize(fm) + pad * 0.7f + fm.stringWidth(label(path)) + pad + 2;
	}

	/**
	 * Draws the badge with its left edge at {@code x}, vertically centred in a line box
	 * starting at {@code lineTop} with height {@code lineHeight}.
	 */
	public static void draw(Graphics2D g, String path, float x, float lineTop, float lineHeight, FontMetrics fm,
			Color background, Color border, Color text, Color icon) {
		float pad = padding(fm);
		float w = width(fm, path) - 2;
		float h = Math.min(lineHeight, fm.getHeight() + 4);
		float y = lineTop + (lineHeight - h) / 2f;
		RoundRectangle2D.Float shape = new RoundRectangle2D.Float(x + 1, y, w, h, h * 0.55f, h * 0.55f);
		g.setColor(background);
		g.fill(shape);
		g.setColor(border);
		g.draw(shape);
		float size = iconSize(fm);
		ChatIcons.draw(g, icon(path), x + 1 + pad, y + (h - size) / 2f, size, icon);
		g.setFont(fm.getFont());
		g.setColor(text);
		g.drawString(label(path), x + 1 + pad + size + pad * 0.7f, y + (h - fm.getHeight()) / 2f + fm.getAscent());
	}
}
