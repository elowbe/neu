package com.jinteractive.shapes;

import java.awt.Graphics2D;

import com.jinteractive.math.Vector2D;

public class Oval extends Shape {
	Vector2D size;

	public Oval(Vector2D position, Vector2D size) {
		super(position, size.mult(.5f));
		this.size = size;

	}

	public void draw(Graphics2D g2d) {
		g2d.drawOval(0, 0, (int) size.x, (int) size.y);
	}

	public void fill(Graphics2D g2d) {
		g2d.fillOval(0, 0, (int) size.x, (int) size.y);
	}

}