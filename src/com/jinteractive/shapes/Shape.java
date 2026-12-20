package com.jinteractive.shapes;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public abstract class Shape {
	public Color borderColor = Colors.clear;
	public Color fillColor = Colors.darkgray;

	private float borderThickness = 8;

	public Vector2D position, origin, offset;
	public float rotation;
	private BasicStroke stroke = new BasicStroke(borderThickness);
	

	public Shape(Vector2D position, Vector2D origin) {
		this.position = position.clone();
		this.offset = position.clone();
		this.origin = origin;
	}

	static float shadowDirection = (float) Math.toRadians(270 + 45);
	static float shadowLength = 25;
	
	public void paint(Graphics2D g2d) {
		g2d.setStroke(stroke);
		g2d.translate((-offset.x), (-offset.y));
		g2d.translate((-origin.x), (-origin.y));

		// g2d.rotate(rotation);
		g2d.setStroke(stroke);
		g2d.setColor(fillColor);
		fill(g2d);
		
		g2d.setStroke(new BasicStroke(stroke.getLineWidth() + 3));
		g2d.setColor(Colors.black);
		draw(g2d);
		
		g2d.setStroke(stroke);
		g2d.setColor(borderColor);
		draw(g2d);
	}

	public void paintShadow(Graphics2D g2d) {

		g2d.setStroke(stroke);
		g2d.translate((-offset.x), (-offset.y));
		g2d.translate((-origin.x), (-origin.y));

		g2d.translate(-Math.cos(shadowDirection - rotation) * shadowLength,
				-Math.sin(shadowDirection - rotation) * shadowLength);
		g2d.setColor(Colors.shadow);
		fill(g2d);

	}

	public abstract void fill(Graphics2D g2d);

	public abstract void draw(Graphics2D g2d);


	public float getBorderThickness() {
		return borderThickness;
	}

	public void setBorderThickness(float borderThickness) {
		this.borderThickness = borderThickness;
		stroke = new BasicStroke(borderThickness);
	}

	public void destroy() {

	}

}
