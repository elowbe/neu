package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.math.BigDecimal;
import java.math.MathContext;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.neo.NeoTheme;

public class SliderDisplay extends Display implements ValuableDisplay {
	public static final boolean VERTICAL = true, HORIZONTAL = false;
	public double value, indicatorLength = 30; // betwwen 0 and 1
	public double max, min;
	protected boolean seek;
	public Color borderColor = NeoTheme.BORDER;
	public Color background = NeoTheme.BACKGROUND;
	public Color indicatorColor = NeoTheme.ACCENT;
	public boolean orientation = HORIZONTAL;
	public boolean rounded, drawLabel = true, drawBox = true;
	public boolean selectable = true;
	public boolean isInteger;
	public String title;
	public String[] values;

	public SliderDisplay(GraphicsPanel panel, Camera camera, Box bounds, float value) {
		super(panel, camera, bounds);
		addBorder(new LabelBorder(this, "") {
			@Override
			public void draw(Graphics2D g2d) {
				setTitle(title);
				super.draw(g2d);
			}
		});
		getBorder().drawBackground = false;
		this.value = value;
		movable = false;
		hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		hoverable = true;
		clipBounds = false;
	}

	public boolean isBar = true;

	public void draw(Graphics2D g2d) {
		if (selectable) {
			hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		} else {
			hoverCursor = new Cursor(Cursor.DEFAULT_CURSOR);
		}

		// Same box as every other Neo control, so sliders line up with inputs and selects.
		if (drawBox) {
			int boxWidth = (int) bounds.size.x, boxHeight = (int) bounds.size.y;
			g2d.setColor(isEnabled() ? background : NeoTheme.PANEL);
			g2d.fillRoundRect(0, 0, boxWidth, boxHeight, NeoTheme.RADIUS, NeoTheme.RADIUS);
			java.awt.Stroke oldStroke = g2d.getStroke();
			g2d.setStroke(NeoTheme.BORDER_STROKE);
			g2d.setColor(isHovered() && isEnabled() ? NeoTheme.ACCENT : borderColor);
			g2d.drawRoundRect(1, 1, boxWidth - 2, boxHeight - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
			g2d.setStroke(oldStroke);
		}
		if(isEnabled()) {
			g2d.setColor(indicatorColor);
		}else {
			g2d.setColor(NeoTheme.DIM);
		}
		indicatorLength = 5;

		if (seek && selectable) {
			Vector2D mouse = getCamera().getWorldMouse();
			if (orientation == HORIZONTAL) {
				// horizontal strip
				float diff = mouse.x - bounds.position.x;
				value = Math.max(0, Math.min(diff / bounds.size.x, 1));
			} else {
				// vertical strip
				float diff = mouse.y - bounds.position.y;
				value = 1 - Math.max(0, Math.min(diff / bounds.size.y, 1));
			}

		} else {
		}
		int radius = Border.CORNER_RADIUS / 2;
		int space = 4;
		int ox = (int) (space);
		int oy = (int) (space);
		if (orientation == HORIZONTAL) {
			// horizontal strip
			if (!isBar) {
				g2d.fillRect((int) (value * (bounds.size.x - indicatorLength)), 0, (int) indicatorLength,
						(int) bounds.size.y);
			} else {
				g2d.fillRoundRect(ox, oy, (int) (value * (bounds.size.x - space * 2)),
						(int) (bounds.size.y - space * 2), radius, radius);
			}

		} else {
			int val = (int) (value * (bounds.size.y - space * 2));
			// vertical strip
			if (!isBar) {
				g2d.fillRect(0, (int) ((1f - value) * (bounds.size.y - indicatorLength)), (int) bounds.size.x,
						(int) indicatorLength);
			} else {
				g2d.fillRoundRect(ox, oy + (int) ((bounds.size.y - space * 2) - val),
						(int) ((bounds.size.x - space * 2)), val, radius, radius);
			}
		}
		if (drawLabel) {
			String valueText = getValueText();
			g2d.setFont(Fonts.FONT_SMALL_BOLD);
			FontMetrics fm = g2d.getFontMetrics();
			int x = (bounds.getWidth() - fm.stringWidth(valueText)) / 2;
			int y = (bounds.getHeight() - fm.getHeight()) / 2 + fm.getAscent();
			g2d.setColor(isEnabled() ? NeoTheme.TEXT : NeoTheme.DIM);
			g2d.drawString(valueText, x, y);
			if (isBar && orientation == HORIZONTAL && isEnabled()) {
				// Where the value overlaps the filled bar, redraw it dark so it stays legible.
				java.awt.Shape clip = g2d.getClip();
				g2d.clipRect(ox, oy, (int) (value * (bounds.size.x - space * 2)), (int) (bounds.size.y - space * 2));
				g2d.setColor(NeoTheme.BACKGROUND);
				g2d.drawString(valueText, x, y);
				g2d.setClip(clip);
			}
		}
		// g2d.drawRoundRect(1, 1, (int) (bounds.size.x), (int) bounds.size.y, 10, 10);
	}

	public String getValueText() {
		if (values == null || values.length == 0) {
			BigDecimal bd = new BigDecimal(((Number) getValue()).doubleValue());
			bd = bd.round(new MathContext(2));
			double rounded = bd.doubleValue();

			String valueText = rounded + "";
			return valueText;
		}
		return values[Math.min((int) (value * values.length), values.length - 1)];
	}

	@Override
	public void think(Float delta) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button.equals(ButtonType.LEFT)) {
			if (isHovered()) {
				seek = true;
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		seek = false;
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	public Object getValue() {
		if (max > min) {
			if (isInteger) {
				return (int) (min + value * (max - min));
			} else {
				return min + value * (max - min);
			}
		}
		if (isInteger) {
			return (int) value;
		} else {
			return value;
		}
	}

	public void setValue(double newVal) {
		if (max > min) {
			value = (newVal - min) / (max - min);
		} else {
			value = Math.max(0, Math.min(1, newVal));
		}

	}

	@Override
	public void setValue(Object value) {
		if(value == null) {
			this.value = 0;
		}else 
		if (value instanceof Number) {
			this.value = ((Number) value).doubleValue();
		}

	}

}
