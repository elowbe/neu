package com.jinteractive.shapes;

import java.awt.Graphics2D;

import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class RoundRectangle extends Shape {
	Vector2D size;

	public RoundRectangle(Vector2D position, Vector2D size) {
		super(position, size.mult(.5f));
		this.size = size;

		
		fillColor = Colors.darkgray;
		
	}

	public void draw(Graphics2D g2d) {
		g2d.drawRoundRect(0, 0, (int) size.x, (int) size.y, 32, 32);
	}

	public void fill(Graphics2D g2d) {
		g2d.fillRoundRect(0, 0, (int) size.x, (int) size.y, 32, 32);
		
	}

}
