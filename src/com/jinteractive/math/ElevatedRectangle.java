package com.jinteractive.math;

import java.awt.geom.Rectangle2D;

public class ElevatedRectangle extends Rectangle2D.Float {
	private static final long serialVersionUID = 1L;
	public float z;

	public ElevatedRectangle(float x, float y, float z, float width, float height) {
		super(x, y, width, height);
		this.z = z;
	}

	public float getZ() {
		return z;
	}

	public void setRect(float x, float y, float z, float width, float height) {
		super.setRect(x, y, width, height);
		this.z = z;
	}
	
	
}
