package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class ScrollDisplay extends Display {
	Display child;
	float scrollX, scrollY, scrollTargetX, scrollTargetY;

	public ScrollDisplay(GraphicsPanel panel, Camera camera, Box box) {
		super(panel, camera, box);
		clipBounds = true;
	}

	public void setChild(Display child) {
		this.child = child;
		child.tether(this);
		child.tetherOffset = new Vector2D();
	}

	public void draw(Graphics2D g2d) {
		
		if (child != null) {
			g2d.translate(-bounds.position.getX()*2, -bounds.position.getY()*2);
			child.draw(g2d);
			child.tetherOffset.x = 0;
			child.tetherOffset.y = 0;
			g2d.translate(bounds.position.getX()*2, bounds.position.getY()*2);
		}
		g2d.setColor(Color.WHITE);

		g2d.drawRect(0, 0, (int) bounds.getWidth()-1, (int) bounds.getHeight()-1);
	}

	public void think(Float delta) {
		if (child != null) {
			child.think(delta);
		}
	}

	public void onFocus() {
		if (child != null) {
			child.onFocus();
		}
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (child != null) {
			child.onMouseDown(mouse, button);
		}
	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (child != null) {
			child.onMouseUp(mouse, button);
		}
	}

	public void onScroll(Vector2D mouse, int amount) {
		if (child != null) {
			child.onScroll(mouse, amount);
		}
	}

}
