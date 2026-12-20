package com.jinteractive.shapes;

import com.jinteractive.math.Vector2D;

public class RegularPolygon extends Polygon {
	public int sides = 3;
	Vector2D size;

	public RegularPolygon(Vector2D position, Vector2D size, int sides) {
		super(position);
		this.size = size;
		this.sides = sides;
		createVertexArray();
	}

	private void createVertexArray() {
		double theta = 2 * Math.PI / sides;
		for (int i = 0; i < sides; ++i) {
			float x = (float) Math.cos(theta * i) * size.x;
			float y = (float) Math.sin(theta * i) * size.y;
			addPoint(x, y);
		}
	}
}
