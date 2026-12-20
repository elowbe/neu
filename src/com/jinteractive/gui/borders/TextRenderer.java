package com.jinteractive.gui.borders;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.lang.ref.SoftReference;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public class TextRenderer {
	public static void drawOutlinedString(Graphics2D g2d, String text, int x, int y, Color textColor,
			Color outlineColor, int outlineWidth) {
		// Early exit for empty text
		if (text == null || text.isEmpty())
			return;

		// Save original settings
		Paint originalPaint = g2d.getPaint();
		Object originalAntiAlias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object originalTextAntiAlias = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);

		try {
			// Force solid colors (no transparency)
			Color solidTextColor = textColor != null ? new Color(textColor.getRGB() & 0xFF_FF_FF, false) : null;
			Color solidOutlineColor = outlineColor != null ? new Color(outlineColor.getRGB() & 0xFF_FF_FF, false)
					: null;

			// Disable antialiasing
			// g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
			// RenderingHints.VALUE_ANTIALIAS_ON);
			// g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
			// RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

			// Draw outline by repeating the text at offsets
			if (solidOutlineColor != null && outlineWidth > 0) {
				g2d.setColor(solidOutlineColor);

				// Draw border using shifted text
				for (int i = -outlineWidth; i <= outlineWidth; i++) {
					for (int j = -outlineWidth; j <= outlineWidth; j++) {
						if (i != 0 || j != 0) { // Skip the center position
							g2d.drawString(text, x + i, y + j);
						}
					}
				}
			}

			// Draw the main text
			if (solidTextColor != null) {
				g2d.setColor(solidTextColor);
				g2d.drawString(text, x, y);
			}

		} finally {
			// Restore original settings
			g2d.setPaint(originalPaint);
			// g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, originalAntiAlias);
			// g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
			// originalTextAntiAlias);
		}
	}

	public static void drawString(Graphics2D g2d, String text, int x, int y, Color textColor) {
// Early exit for empty text
		if (text == null || text.isEmpty())
			return;

// Save original settings
		Paint originalPaint = g2d.getPaint();
		Object originalAntiAlias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object originalTextAntiAlias = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);

		try {
// Force solid colors (no transparency)
			Color solidTextColor = textColor != null ? new Color(textColor.getRGB() & 0xFF_FF_FF, false) : null;

// Draw the main text
			if (solidTextColor != null) {
				g2d.setColor(solidTextColor);
				g2d.drawString(text, x, y);
			}

		} finally {
// Restore original settings
			g2d.setPaint(originalPaint);
// g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, originalAntiAlias);
// g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, originalTextAntiAlias);
		}
	}
}