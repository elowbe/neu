package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;
import java.math.BigDecimal;
import java.math.MathContext;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class ToggleButton extends Display implements ValuableDisplay {
	public boolean checked;
	public String title;
	public Color borderColor = InputDisplay.defaultColor;
	public Color background = Colors.darkgray;
	public Color indicatorColor = Color.white;
	private static final Box default_bounds = new Box(0, 0, MonoDisplay.getFullCellHeight() * 1.5f * 2,
			MonoDisplay.getFullCellHeight() * 1.5f);

	public ToggleButton(GraphicsPanel panel, Camera camera, String title, Box bounds, boolean checked) {
		super(panel, camera, bounds);
		TitledBorder b = new TitledBorder("outline", "", this, borderColor, true, 3, 5, 5, 5, 5) {
			@Override
			public void draw(Graphics2D g2d) {
				setTitle(title);
				super.draw(g2d);
			}
		};
		b.drawBackground = false;
		setBorder(b);
		this.checked = checked;
		movable = false;
		hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		hoverable = true;
		clipBounds = false;
	}

	public ToggleButton(GraphicsPanel panel, Camera camera, String title, boolean checked) {
		this(panel, camera, title, default_bounds.clone(), checked);
	}

	public ToggleButton(GraphicsPanel panel, Camera camera, String title) {
		this(panel, camera, title, default_bounds.clone(), false);
	}

	@Deprecated
	public boolean isChecked() {
		return checked;
	}

	@Deprecated
	public void setChecked(boolean val) {
		checked = val;
	}

	private double valx;
	private double x;

	public void draw(Graphics2D g2d) {
		if (isEnabled()) {
			hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		} else {
			hoverCursor = new Cursor(Cursor.DEFAULT_CURSOR);
		}

		if (isHovered()) {
			getBorder().color = borderColor.brighter();

		} else {
			getBorder().color = Colors.gray;

		}
		bounds.size.x = 70;
		bounds.size.y = bounds.size.x / 1.75f;
		int radius = (int) (bounds.size.x * .15);
		int space = 5;
		int ox = -space;
		int oy = (int) (space);
		int height = (int) (bounds.size.y - 12);
		int width = height;

		valx = ox;
		g2d.setColor( Colors.gray);
		g2d.fillRoundRect(ox, oy, (int) ((bounds.size.x)), (int) (bounds.size.y), radius, radius);
		g2d.setColor(Colors.lightgray);
		boolean val = (boolean) getValue();
		if (val) {
			valx = ox + bounds.size.x - width - space * 2;
			g2d.setColor(indicatorColor);
		}
		x += (valx - x) * .5;
		g2d.fillRoundRect((int) (x + (val ? space : space)), oy + space+1, width, height, radius, radius);
//			g2d.drawRoundRect(ox, oy, (int) (value * (getBorder().getBounds().size.x)),
//					(int) (bounds.size.y - getBorder().thickness / 2), radius, radius);

		int x = bounds.getWidth() / 2 - width / 2;
		int y = bounds.getHeight() / 2 + height / 2 - 2;

		g2d.setColor(Color.black);

		g2d.setColor(Color.black);

		getBorder().setEnabled(false);
		// g2d.drawRoundRect(1, 1, (int) (bounds.size.x), (int) bounds.size.y, 10, 10);
		
	}

	@Override
	public void think(Float delta) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {

	}

	private void toggle() {

		setValue(!checked);
		onToggle(checked);
	}

	public void onToggle(boolean newValue) {

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (isHovered() == false)
			return;
		if (button.equals(ButtonType.LEFT)) {
			toggle();
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	void drawLabel(Graphics2D g2d, String label, double x, double y) {
		int width = MonoDisplay.getFullCellWidth();
		int height = MonoDisplay.getFullCellHeight();
		Color savedColor = g2d.getColor();
		g2d.setColor(Colors.black);
		g2d.fillRoundRect((int) (x), (int) (y - height + height / 4), width * label.length(), height,
				Border.CORNER_RADIUS / 2, Border.CORNER_RADIUS / 2);
		g2d.drawRoundRect((int) (x), (int) (y - height + height / 4), width * label.length(), height,
				Border.CORNER_RADIUS / 2, Border.CORNER_RADIUS / 2);
		for (int i = 0; i < label.length(); i++) {
			g2d.setColor(Color.black);

			g2d.setColor(savedColor);
			g2d.drawString(label.charAt(i) + "", (int) (x + i * width + 1), (int) (y));
		}
	}

	public Object getValue() {
		return checked;
	}

	public void setValue(boolean checked) {
		this.checked = checked;
	}

	@Override
	public void setValue(Object value) {
		if (value instanceof Boolean) {
			setChecked((Boolean) value);
		}
	}
}
