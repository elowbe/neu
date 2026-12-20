package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class ButtonpadDisplay extends Display {
	private boolean pressed;
	public boolean toggle;
	BasicStroke s = new BasicStroke(2);

	public ButtonpadDisplay(GraphicsPanel panel, Camera camera, Box box) {
		super(panel, camera, box);
		movable = false;
		hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		hoverable = true;
	}

	public void draw(Graphics2D g2d) {
		g2d.setColor(Color.white);
		g2d.setStroke(s);
		g2d.drawRoundRect(0, 0, (int) bounds.size.x, (int) bounds.size.y, 16, 16);
		if (pressed) {
			g2d.fillRoundRect(0, 0, (int) bounds.size.x, (int) bounds.size.y, 16, 16);
		}
	}
	
	

	@Override
	public void think(Float delta) {

	}

	public boolean getValue() {
		return pressed;
	}

	public void setValue(boolean value) {
		pressed = value;
	}
	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT) {
			if (!toggle) {
				pressed = true;
			} else {
				pressed = !pressed;
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (!toggle) {
			pressed = false;
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}
}
