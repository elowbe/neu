package com.jinteractive.shapes;

import java.awt.Graphics2D;

import com.jinteractive.math.Vector2D;

public class Rectangle extends Shape {
	Vector2D size;

	public Rectangle(Vector2D position, Vector2D size) {
		super(position, size.mult(.5f));
		this.size = size;
		
	}

	public void draw(Graphics2D g2d) {
		g2d.drawRect(0, 0, (int) size.x, (int) size.y);
	}

	public void fill(Graphics2D g2d) {
		g2d.fillRect(0, 0, (int) size.x, (int) size.y);
	}

}
