package com.jinteractive.math;

import java.awt.Point;

public class Vector2D extends Point.Float {
	private static final long serialVersionUID = 1L;
	private static final Vector2D ZERO = new Vector2D();
	public static Vector2D zero() {
		return ZERO.clone();
	}
	
	public Vector2D(float i, float j) {
		this.x = i;
		this.y = j;
	}

	public Vector2D() {
		this(0, 0);
	}

	public Vector2D(double d, double e) {
		this((float) d, (float) e);
	}

	public Vector2D clone() {
		return new Vector2D(this.x+0, this.y+0);
	}

	public Vector2D set(Vector2D v) {
		x = v.x;
		y = v.y;
		return v;
	}

	public Vector2D set(float x, float y) {
		this.x = x;
		this.y = y;
		return this;
	}
	public Vector2D set(double x, double y) {
		this.x = (float) x;
		this.y = (float) y;
		return this;
	}

	public Vector2D add(Vector2D v) {
		float nx = x + v.x;
		float ny = y + v.y;
		return new Vector2D(nx, ny);
	}

	public Vector2D sub(Vector2D v) {
		float nx = x - v.x;
		float ny = y - v.y;
		return new Vector2D(nx, ny);
	}

	public Vector2D mult(Vector2D v) {
		float nx = x * v.x;
		float ny = y * v.y;
		return new Vector2D(nx, ny);
	}

	public Vector2D div(Vector2D v) {
		float nx = x / v.x;
		float ny = y / v.y;
		return new Vector2D(nx, ny);
	}

	public Vector2D mult(float scalar) {
		float nx = x * scalar;
		float ny = y * scalar;
		return new Vector2D(nx, ny);

	}

	public Vector2D inverse() {
		return new Vector2D(1.0f / x, 1.0f / y);
	}

	public Vector2D neg() {
		return new Vector2D(-x, -y);
	}

	public String toString() {
		float xx = (float) (Math.round(x * 100.0) / 100.0);
		float yy = (float) (Math.round(y * 100.0) / 100.0);
		return "(" + xx + "," + yy + ")";
	}
	public String toPreciseString() {
		return "(" + x + "," + y + ")";
	}
	public static Vector2D fromString(String s) {
		String xStr = s.substring(1, s.indexOf(",") - 1);
		String yStr = s.substring(s.indexOf(",") + 1, s.length() - 1);
		return new Vector2D(java.lang.Float.parseFloat(xStr), java.lang.Float.parseFloat(yStr));
	}

	public Vector2D round() {
		return new Vector2D((int) x, (int) y);
	}

	public Vector2D getUnitVector() {
		float div = (Math.max(Math.abs(x), Math.abs(y)));
		Vector2D u = new Vector2D(this.x / div, this.y / div);
		return u;
	}

	public float magnitude() {
		return (float) Math.sqrt(x * x + y * y);
	}

	public float direction() {
		return (float) Math.atan2(y, x);
	}

	public Vector2D rotateAround(Vector2D center, float rotation) {
		float sin = (float) Math.sin(rotation);
		float cos = (float) Math.cos(rotation);
		float nx = cos * (x - center.x) - sin * (y - center.y) + center.x;
		float ny = sin * (x - center.x) + cos * (y - center.y) + center.y;
		return new Vector2D(nx, ny);
	}

	public float dot(Vector2D other) {
		return x * other.x + y * other.y;
	}

	public Vector2D abs() {
		return new Vector2D(Math.abs(x), Math.abs(y));
	}

	public float area() {
		return x * y;
	}
	// Add these methods to your Vector2D class:

	/**
	 * Linear interpolation between this vector and target vector
	 * @param target The target vector to interpolate towards
	 * @param t Interpolation factor (0.0 = this vector, 1.0 = target vector)
	 * @return New interpolated vector
	 */
	public Vector2D lerp(Vector2D target, float t) {
	    float nx = x + (target.x - x) * t;
	    float ny = y + (target.y - y) * t;
	    return new Vector2D(nx, ny);
	}

	/**
	 * Returns a normalized (unit) vector in the same direction
	 * @return New normalized vector with magnitude of 1.0
	 */
	public Vector2D normalized() {
	    float mag = magnitude();
	    if (mag == 0) {
	        return new Vector2D(0, 0);
	    }
	    return new Vector2D(x / mag, y / mag);
	}

	/**
	 * Alias for magnitude() - more common naming convention
	 * @return The length/magnitude of this vector
	 */
	public float length() {
	    return magnitude();
	}

	/**
	 * Alias for mult() - more common naming convention
	 * @param scalar Scalar value to multiply by
	 * @return New scaled vector
	 */
	public Vector2D mul(float scalar) {
	    return mult(scalar);
	}

	/**
	 * Distance between this vector and another vector
	 * @param other The other vector
	 * @return Distance between the two points
	 */
	public float distance(Vector2D other) {
	    return sub(other).magnitude();
	}

	/**
	 * Distance squared (more efficient when you only need to compare distances)
	 * @param other The other vector
	 * @return Distance squared between the two points
	 */
	public float distanceSquared(Vector2D other) {
	    float dx = x - other.x;
	    float dy = y - other.y;
	    return dx * dx + dy * dy;
	}
}
