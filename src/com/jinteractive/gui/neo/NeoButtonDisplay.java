package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Stroke;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.ButtonCallback;

public class NeoButtonDisplay extends Display {
	private static final long serialVersionUID = 1L;
	public String label;
	public ButtonCallback callback;
	public Color color = NeoTheme.ACCENT;
	private Integer preferredWidth = null; // Optional preferred width

	public NeoButtonDisplay(Camera camera, Font font, String label) {
		super(camera.graphicsPanel, camera, new Box(0, 0, 1, 1));
		this.font = font;
		this.label = label;

	}

	/**
	 * Set a preferred width for the button. If set, the button will use this width
	 * instead of calculating it from the text. Set to null to use auto-width.
	 */
	public void setPreferredWidth(int width) {
		this.preferredWidth = width > 0 ? width : null;
	}

	/**
	 * Set the background color of the button. If not set, defaults to the active
	 * Neo accent color.
	 */
	public void setBackgroundColor(Color bgColor) {
		if (bgColor != null) {
			this.color = bgColor;
		}
	}

	@Override
	public void draw(Graphics2D g2d) {

		Font saveFont = g2d.getFont();
		g2d.setFont(font.deriveFont(Font.BOLD));
		FontMetrics fm = g2d.getFontMetrics();
		String text = label.toUpperCase();
		int width = preferredWidth != null ? preferredWidth : fm.stringWidth(text) + NeoTheme.PADDING * 4;
		int height = NeoTheme.CONTROL_HEIGHT;
		bounds.size.x = width;
		bounds.size.y = height;
		LabelBorder.apply(this, "");
		boolean hovered = isHovered() && isEnabled();
		Color fill = !isEnabled() ? NeoTheme.PANEL_HOVER : hovered ? color.brighter() : color;
		g2d.setColor(fill);
		g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		Stroke oldStroke = g2d.getStroke();
		g2d.setStroke(NeoTheme.BORDER_STROKE);
		g2d.setColor(isEnabled() ? fill : NeoTheme.BORDER);
		g2d.drawRoundRect(1, 1, width - 2, height - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
		g2d.setStroke(oldStroke);
		g2d.setColor(!isEnabled() ? NeoTheme.DIM : isDark(fill) ? NeoTheme.TEXT : NeoTheme.BACKGROUND);
		g2d.drawString(text, (width - fm.stringWidth(text)) / 2, (height - fm.getHeight()) / 2 + fm.getAscent());
		g2d.setFont(saveFont);
	}

	private static boolean isDark(Color color) {
		return color.getRed() * 299 + color.getGreen() * 587 + color.getBlue() * 114 < 128_000;
	}

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		if (isHovered() && isEnabled()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub

	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			if (callback != null) {
				callback.act();
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub

	}

}
