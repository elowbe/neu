package com.jinteractive.math;

public class Vector3D extends Vector2D {
	public float z;
	private static final long serialVersionUID = 1L;

	public Vector3D(float i, float j, float k) {
		this.x = i;
		this.y = j;
		this.z = k;
	}

	public Vector3D() {
		this(0, 0, 0);
	}

	public Vector3D(double d, double e, double p) {
		this((float) d, (float) e, (float) p);
	}

	public Vector3D(Vector3D vector) {
		set(vector);
	}

	public Vector3D(String load) {
		String[] split = load.trim().replace("(", "").replace(")", "").split(",");
		x = parseFloat(split[0]);
		y = parseFloat(split[1]);
		z = parseFloat(split[2]);
	}

	public static float parseFloat(String s) {
		return java.lang.Float.parseFloat(s);
	}

	public Vector3D clone() {
		return new Vector3D(this.x, this.y, this.z);
	}

	public Vector3D set(Vector3D v) {
		x = v.x;
		y = v.y;
		z = v.z;
		return v;
	}

	public Vector3D set(float x, float y, float z) {
		this.x = x;
		this.y = y;
		this.z = z;
		return this;
	}

	public Vector3D add(Vector3D v) {
		float nx = x + v.x;
		float ny = y + v.y;
		float nz = z + v.z;
		return new Vector3D(nx, ny, nz);
	}

	public Vector3D sub(Vector3D v) {
		float nx = x - v.x;
		float ny = y - v.y;
		float nz = z - v.z;
		return new Vector3D(nx, ny, nz);
	}

	public Vector3D mult(Vector3D v) {
		float nx = x * v.x;
		float ny = y * v.y;
		float nz = z * v.z;
		return new Vector3D(nx, ny, nz);
	}

	public Vector3D div(Vector3D v) {
		float nx = x / v.x;
		float ny = y / v.y;
		float nz = z / v.z;
		return new Vector3D(nx, ny, nz);
	}

	public Vector3D mult(float scalar) {
		float nx = x * scalar;
		float ny = y * scalar;
		float nz = z * scalar;
		return new Vector3D(nx, ny, nz);

	}

	public Vector3D inverse() {
		return new Vector3D(1.0f / x, 1.0f / y, 1.0f / z);
	}

	public Vector3D neg() {
		return new Vector3D(-x, -y, -z);
	}

	public String toString() {
		return "(" + x + "," + y + "," + z + ")";
	}

	public Vector3D round() {
		return new Vector3D((int) x, (int) y, (int) z);
	}

	public Vector3D getUnitVector() {
		float div = (Math.max(Math.max(Math.abs(x), Math.abs(y)), Math.abs(z)));
		Vector3D u = new Vector3D(this.x / div, this.y / div, this.z / div);
		return u;
	}

	public float magnitude() {
		return (float) Math.sqrt(x * x + y * y + z * z);
	}

	public float direction() {
		return (float) Math.atan2(y, x);
	}

	public Vector3D rotateAround(Vector3D center, float rotation) {
		float sin = (float) Math.sin(rotation);
		float cos = (float) Math.cos(rotation);
		float nx = cos * (x - center.x) - sin * (y - center.y) + center.x;
		float ny = sin * (x - center.x) + cos * (y - center.y) + center.y;
		return new Vector3D(nx, ny, z);
	}

	public Vector3D rotateAroundSigma(Vector3D center, float rotation) {
		float sin = (float) Math.sin(rotation);
		float cos = (float) Math.cos(rotation);
		float nx = cos * (x - center.x) - sin * (z - center.z) + center.x;
		float nz = sin * (x - center.x) + cos * (z - center.z) + center.z;
		return new Vector3D(nx, y, nz);
	}

	public static Vector3D cross(Vector3D A, Vector3D B) {
		return new Vector3D(A.y * B.z - A.z * B.y, A.z * B.x - A.x * B.z, A.x * B.y - A.y * B.x);

	}

	public static float dot(Vector3D A, Vector3D B) {
		return A.x * B.x + A.y * B.y + A.z * B.z;
	}

	public float directionSigma() {
		return (float) Math.atan2(z, x);
	}
	
	public Vector3D abs() {
		return new Vector3D(Math.abs(x), Math.abs(y), Math.abs(z));
	}
}
