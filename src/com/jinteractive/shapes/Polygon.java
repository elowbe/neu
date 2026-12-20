package com.jinteractive.shapes;

import java.awt.Graphics2D;
import java.util.ArrayList;

import com.jinteractive.math.Vector2D;

public class Polygon extends Shape {
	public int sides = 3;
	java.awt.Polygon poly = new java.awt.Polygon();
	private ArrayList<Vector2D> vertices = new ArrayList<Vector2D>();

	public Polygon(Vector2D position) {
		super(position, new Vector2D());

	}

	public void addPoint(float x, float y) {
		poly.addPoint((int) x, (int) y);
		

	}

	@Override
	public void fill(Graphics2D g2d) {
		g2d.fillPolygon(poly);
	}

	@Override
	public void draw(Graphics2D g2d) {
		g2d.drawPolygon(poly);
	}

}
