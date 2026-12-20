package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class CheckboxDisplay extends Row implements ValuableDisplay {
	public Display check;
	public boolean checked;

	public class CheckDisplay extends Display {
		CheckboxDisplay parent;

		public CheckDisplay(CheckboxDisplay parent) {
			super(parent.graphicsPanel, parent.getCamera(),
					new Box(0, 0, MonoDisplay.getFullCellHeight() * 4, MonoDisplay.getFullCellHeight() * 4));
			this.parent = parent;
			movable = false;
		}

		@Override
		public void draw(Graphics2D g2d) {
			if (isEnabled()) {
				g2d.setColor(Color.WHITE);
			} else {
				g2d.setColor(Color.GRAY);
			}
			g2d.setStroke(new BasicStroke(3));
			bounds.size.set(MonoDisplay.getFullCellHeight() * 1.5f, MonoDisplay.getFullCellHeight() * 1.5f);
			g2d.drawRoundRect(0, 0, (int) bounds.size.x, (int) bounds.size.y, Border.CORNER_RADIUS,
					Border.CORNER_RADIUS);
			if (checked) {
				g2d.fillRoundRect(5, 5, (int) bounds.size.x - 10, (int) bounds.size.y - 10, Border.CORNER_RADIUS / 2,
						Border.CORNER_RADIUS / 2);
			}

		}

		@Override
		public void think(Float delta) {
			// TODO Auto-generated method stub

			if (bounds.contains(getCamera().getWorldMouse())) {
				Display.setHovered(parent);
			}
		}

		@Override
		public void onFocus() {
			// TODO Auto-generated method stub

		}

		@Override
		public void onMouseDown(Vector2D mouse, ButtonType button) {
			// TODO Auto-generated method stub
			if (bounds.contains(getCamera().getWorldMouse())) {
				checked = !checked;
				onChecked(checked);
			}
		}

		@Override
		public void onMouseUp(Vector2D mouse, ButtonType button) {
			// TODO Auto-generated method stub

		}

		@Override
		public void onScroll(Vector2D mouse, int amount) {
			// TODO Auto-generated method stub

		}

	}

	public CheckboxDisplay(GraphicsPanel panel, Camera camera, String label) {
		super(panel, camera);
		getBorder("outline").set(0, 0);
		Display parent = this;
		movable = false;
		check = new CheckDisplay(this);
		check.hoverCursor = graphicsPanel.getHand();
		clipBounds = false;
		// check.addBorder(new Border("outline", this, new BasicStroke(2), Color.white,
		// true, 0, 0));
		check.focusable = false;
		check.hoverable = true;
		add(check);

		hoverable = false;
		add(Column.wrap(new SpaceDisplay(panel, camera, new Box(0, 0, 10, 50))));
	}
	@Override
	public void draw(Graphics2D g2d) {
		// TODO Auto-generated method stub
		super.draw(g2d);
	}
	private int getMaxStringWidth(Graphics2D g2d, String label) {
		FontMetrics fm = g2d.getFontMetrics();
		int maxWidth = 0;
		for (char c : label.toCharArray()) {
			maxWidth = Math.max(maxWidth, fm.charWidth(c));
		}
		return maxWidth;
	}

	void drawLabel(Graphics2D g2d, String label, double x, double y) {

		Color savedColor = g2d.getColor();
		Font saveFont = g2d.getFont();
		try {
			g2d.setFont(Fonts.FONT_BOLD_ITALIC.deriveFont(32f));
			g2d.setColor(Colors.black);
			FontMetrics fm = g2d.getFontMetrics();
			int acc = 0;
			int maxWidth = 0;
			for (int i = 0; i < label.length(); i++) {

				// Width is advance width of character
				int width = fm.charWidth(label.charAt(i));
				if (width > maxWidth) {
					maxWidth = width;
				}
			}
			for (int i = 0; i < label.length(); i++) {

				// Width is advance width of character
				int width = maxWidth;

				// Height is total height of font
				int height = fm.getHeight();

				g2d.setColor(Color.black);

				g2d.setColor(savedColor);

				g2d.drawString(label.charAt(i) + "", (int) (x + acc + 1), (int) (y));
				acc += width;
			}
		} finally {
			g2d.setFont(saveFont);
		}
	}
	public CheckboxCallback callback;

	public void onChecked(boolean newValue) {
		if (callback != null) {
			callback.onChecked(newValue);
		}
	}

	public boolean isChecked() {
		return checked;
	}

	public Object getValue() {
		return isChecked();
	}

	public void setChecked(boolean checked) {
		this.checked = checked;
	}

	public void setValue(boolean checked) {
		setChecked(checked);
	}

	@Override
	public void setValue(Object value) {
		if (value instanceof Boolean) {
			setChecked((Boolean) value);
		}
	}
}
