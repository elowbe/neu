package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class SpaceDisplay extends Display {
	public SpaceDisplay(GraphicsPanel panel, Camera camera, Box bounds) {
		super(panel, camera, bounds);
		focusable = false;
		visible = true;
		// addBorder(new Border("outline", this, new BasicStroke(2), Color.white, true,
		// 0, 0));
		hoverable = false;
		hidden = false;
	}

	@Override
	public void draw(Graphics2D g2d) {
	}

	@Override
	public void think(Float delta) {
		movable = false;
		hoverable = false;
		focusable = false;
		hoverable = false;

	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	public static SpaceDisplay create(Display parent, int width, int height) {
		if (parent == null)
			return null;
		return new SpaceDisplay(parent.graphicsPanel, parent.getCamera(), new Box(0, 0, width, height));
	}

}
