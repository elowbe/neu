package com.loom.gpu;

import java.util.Arrays;

/**
 * Immutable 4x4 float matrix in OpenGL (column-major) order, for UiCanvas GPU
 * scripts. Every operation returns a new matrix, so values can be shared
 * safely: {@code Mat4 mvp = projection * view * model} (Groovy maps {@code *}
 * to {@link #multiply(Mat4)}). Angles are in radians unless a name says
 * degrees. Pass a Mat4 straight to {@code shader.set("uMvp", mvp)}.
 */
public final class Mat4 {
	/** Column-major values: element (row r, column c) is {@code m[c * 4 + r]}. */
	final float[] m;

	private Mat4(float[] values) {
		this.m = values;
	}

	/** Wraps 16 column-major values (copied). */
	public static Mat4 of(float... values) {
		if (values == null || values.length != 16)
			throw new IllegalArgumentException("Mat4.of needs 16 column-major values");
		return new Mat4(values.clone());
	}

	public static Mat4 identity() {
		float[] r = new float[16];
		r[0] = r[5] = r[10] = r[15] = 1f;
		return new Mat4(r);
	}

	/** Perspective projection; fovYDegrees is the vertical field of view. */
	public static Mat4 perspective(double fovYDegrees, double aspect, double near, double far) {
		float f = (float) (1.0 / Math.tan(Math.toRadians(fovYDegrees) / 2.0));
		float[] r = new float[16];
		r[0] = (float) (f / aspect);
		r[5] = f;
		r[10] = (float) ((far + near) / (near - far));
		r[11] = -1f;
		r[14] = (float) (2.0 * far * near / (near - far));
		return new Mat4(r);
	}

	/** Orthographic projection. For pixel space use ortho(0, width, height, 0, -1, 1). */
	public static Mat4 ortho(double left, double right, double bottom, double top, double near, double far) {
		float[] r = new float[16];
		r[0] = (float) (2.0 / (right - left));
		r[5] = (float) (2.0 / (top - bottom));
		r[10] = (float) (-2.0 / (far - near));
		r[12] = (float) (-(right + left) / (right - left));
		r[13] = (float) (-(top + bottom) / (top - bottom));
		r[14] = (float) (-(far + near) / (far - near));
		r[15] = 1f;
		return new Mat4(r);
	}

	/** View matrix looking from eye at center, with the given up direction. */
	public static Mat4 lookAt(double ex, double ey, double ez, double cx, double cy, double cz, double ux, double uy,
			double uz) {
		double fx = cx - ex, fy = cy - ey, fz = cz - ez;
		double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
		if (fl == 0)
			return identity();
		fx /= fl; fy /= fl; fz /= fl;
		double sx = fy * uz - fz * uy, sy = fz * ux - fx * uz, sz = fx * uy - fy * ux;
		double sl = Math.sqrt(sx * sx + sy * sy + sz * sz);
		if (sl == 0) { sx = 1; sy = 0; sz = 0; sl = 1; }
		sx /= sl; sy /= sl; sz /= sl;
		double vx = sy * fz - sz * fy, vy = sz * fx - sx * fz, vz = sx * fy - sy * fx;
		float[] r = new float[16];
		r[0] = (float) sx; r[4] = (float) sy; r[8] = (float) sz;
		r[1] = (float) vx; r[5] = (float) vy; r[9] = (float) vz;
		r[2] = (float) -fx; r[6] = (float) -fy; r[10] = (float) -fz;
		r[12] = (float) -(sx * ex + sy * ey + sz * ez);
		r[13] = (float) -(vx * ex + vy * ey + vz * ez);
		r[14] = (float) (fx * ex + fy * ey + fz * ez);
		r[15] = 1f;
		return new Mat4(r);
	}

	public static Mat4 lookAt(float[] eye, float[] center, float[] up) {
		return lookAt(eye[0], eye[1], eye[2], center[0], center[1], center[2], up[0], up[1], up[2]);
	}

	public static Mat4 translation(double x, double y, double z) {
		Mat4 r = identity();
		r.m[12] = (float) x;
		r.m[13] = (float) y;
		r.m[14] = (float) z;
		return r;
	}

	public static Mat4 scaling(double x, double y, double z) {
		Mat4 r = identity();
		r.m[0] = (float) x;
		r.m[5] = (float) y;
		r.m[10] = (float) z;
		return r;
	}

	/** Uniform scaling by s. */
	public static Mat4 scaling(double s) {
		return scaling(s, s, s);
	}

	/** Rotation of angle radians around the axis (x, y, z). */
	public static Mat4 rotation(double angle, double x, double y, double z) {
		double l = Math.sqrt(x * x + y * y + z * z);
		if (l == 0)
			return identity();
		x /= l; y /= l; z /= l;
		double c = Math.cos(angle), s = Math.sin(angle), t = 1 - c;
		float[] r = new float[16];
		r[0] = (float) (t * x * x + c);
		r[1] = (float) (t * x * y + s * z);
		r[2] = (float) (t * x * z - s * y);
		r[4] = (float) (t * x * y - s * z);
		r[5] = (float) (t * y * y + c);
		r[6] = (float) (t * y * z + s * x);
		r[8] = (float) (t * x * z + s * y);
		r[9] = (float) (t * y * z - s * x);
		r[10] = (float) (t * z * z + c);
		r[15] = 1f;
		return new Mat4(r);
	}

	/** this × other (other is applied first to a vector). */
	public Mat4 mul(Mat4 other) {
		float[] a = m, b = other.m, r = new float[16];
		for (int c = 0; c < 4; c++)
			for (int row = 0; row < 4; row++)
				r[c * 4 + row] = a[row] * b[c * 4] + a[4 + row] * b[c * 4 + 1] + a[8 + row] * b[c * 4 + 2]
						+ a[12 + row] * b[c * 4 + 3];
		return new Mat4(r);
	}

	/** Groovy operator {@code a * b}. */
	public Mat4 multiply(Mat4 other) {
		return mul(other);
	}

	public Mat4 translate(double x, double y, double z) {
		return mul(translation(x, y, z));
	}

	public Mat4 scale(double x, double y, double z) {
		return mul(scaling(x, y, z));
	}

	public Mat4 scale(double s) {
		return mul(scaling(s, s, s));
	}

	public Mat4 rotate(double angle, double x, double y, double z) {
		return mul(rotation(angle, x, y, z));
	}

	public Mat4 rotateX(double angle) {
		return rotate(angle, 1, 0, 0);
	}

	public Mat4 rotateY(double angle) {
		return rotate(angle, 0, 1, 0);
	}

	public Mat4 rotateZ(double angle) {
		return rotate(angle, 0, 0, 1);
	}

	public Mat4 transpose() {
		float[] r = new float[16];
		for (int c = 0; c < 4; c++)
			for (int row = 0; row < 4; row++)
				r[row * 4 + c] = m[c * 4 + row];
		return new Mat4(r);
	}

	/** Inverse, or identity if the matrix is singular. */
	public Mat4 inverse() {
		float[] a = m, inv = new float[16];
		inv[0] = a[5] * a[10] * a[15] - a[5] * a[11] * a[14] - a[9] * a[6] * a[15] + a[9] * a[7] * a[14] + a[13] * a[6] * a[11] - a[13] * a[7] * a[10];
		inv[4] = -a[4] * a[10] * a[15] + a[4] * a[11] * a[14] + a[8] * a[6] * a[15] - a[8] * a[7] * a[14] - a[12] * a[6] * a[11] + a[12] * a[7] * a[10];
		inv[8] = a[4] * a[9] * a[15] - a[4] * a[11] * a[13] - a[8] * a[5] * a[15] + a[8] * a[7] * a[13] + a[12] * a[5] * a[11] - a[12] * a[7] * a[9];
		inv[12] = -a[4] * a[9] * a[14] + a[4] * a[10] * a[13] + a[8] * a[5] * a[14] - a[8] * a[6] * a[13] - a[12] * a[5] * a[10] + a[12] * a[6] * a[9];
		inv[1] = -a[1] * a[10] * a[15] + a[1] * a[11] * a[14] + a[9] * a[2] * a[15] - a[9] * a[3] * a[14] - a[13] * a[2] * a[11] + a[13] * a[3] * a[10];
		inv[5] = a[0] * a[10] * a[15] - a[0] * a[11] * a[14] - a[8] * a[2] * a[15] + a[8] * a[3] * a[14] + a[12] * a[2] * a[11] - a[12] * a[3] * a[10];
		inv[9] = -a[0] * a[9] * a[15] + a[0] * a[11] * a[13] + a[8] * a[1] * a[15] - a[8] * a[3] * a[13] - a[12] * a[1] * a[11] + a[12] * a[3] * a[9];
		inv[13] = a[0] * a[9] * a[14] - a[0] * a[10] * a[13] - a[8] * a[1] * a[14] + a[8] * a[2] * a[13] + a[12] * a[1] * a[10] - a[12] * a[2] * a[9];
		inv[2] = a[1] * a[6] * a[15] - a[1] * a[7] * a[14] - a[5] * a[2] * a[15] + a[5] * a[3] * a[14] + a[13] * a[2] * a[7] - a[13] * a[3] * a[6];
		inv[6] = -a[0] * a[6] * a[15] + a[0] * a[7] * a[14] + a[4] * a[2] * a[15] - a[4] * a[3] * a[14] - a[12] * a[2] * a[7] + a[12] * a[3] * a[6];
		inv[10] = a[0] * a[5] * a[15] - a[0] * a[7] * a[13] - a[4] * a[1] * a[15] + a[4] * a[3] * a[13] + a[12] * a[1] * a[7] - a[12] * a[3] * a[5];
		inv[14] = -a[0] * a[5] * a[14] + a[0] * a[6] * a[13] + a[4] * a[1] * a[14] - a[4] * a[2] * a[13] - a[12] * a[1] * a[6] + a[12] * a[2] * a[5];
		inv[3] = -a[1] * a[6] * a[11] + a[1] * a[7] * a[10] + a[5] * a[2] * a[11] - a[5] * a[3] * a[10] - a[9] * a[2] * a[7] + a[9] * a[3] * a[6];
		inv[7] = a[0] * a[6] * a[11] - a[0] * a[7] * a[10] - a[4] * a[2] * a[11] + a[4] * a[3] * a[10] + a[8] * a[2] * a[7] - a[8] * a[3] * a[6];
		inv[11] = -a[0] * a[5] * a[11] + a[0] * a[7] * a[9] + a[4] * a[1] * a[11] - a[4] * a[3] * a[9] - a[8] * a[1] * a[7] + a[8] * a[3] * a[5];
		inv[15] = a[0] * a[5] * a[10] - a[0] * a[6] * a[9] - a[4] * a[1] * a[10] + a[4] * a[2] * a[9] + a[8] * a[1] * a[6] - a[8] * a[2] * a[5];
		float det = a[0] * inv[0] + a[1] * inv[4] + a[2] * inv[8] + a[3] * inv[12];
		if (det == 0)
			return identity();
		float invDet = 1f / det;
		for (int i = 0; i < 16; i++)
			inv[i] *= invDet;
		return new Mat4(inv);
	}

	/** Transforms the point (x, y, z, 1); returns {x, y, z, w}. */
	public float[] transform(double x, double y, double z) {
		return transform(x, y, z, 1);
	}

	public float[] transform(double x, double y, double z, double w) {
		float[] r = new float[4];
		for (int row = 0; row < 4; row++)
			r[row] = (float) (m[row] * x + m[4 + row] * y + m[8 + row] * z + m[12 + row] * w);
		return r;
	}

	/** A copy of the 16 column-major values. */
	public float[] toArray() {
		return m.clone();
	}

	@Override
	public String toString() {
		return "Mat4" + Arrays.toString(m);
	}
}
