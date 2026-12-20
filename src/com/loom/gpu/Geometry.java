package com.loom.gpu;

/** Built-in meshes as {vertices, indices}, layout "position:3 normal:3 uv:2", counter-clockwise front faces. */
final class Geometry {
	static final String LAYOUT = "position:3 normal:3 uv:2";

	private Geometry() {
	}

	static float[][] quad() {
		return new float[][] { { -.5f, -.5f, 0, 0, 0, 1, 0, 0, .5f, -.5f, 0, 0, 0, 1, 1, 0, .5f, .5f, 0, 0, 0, 1, 1,
				1, -.5f, .5f, 0, 0, 0, 1, 0, 1 }, { 0, 1, 2, 0, 2, 3 } };
	}

	static float[][] plane() {
		return new float[][] { { -.5f, 0, .5f, 0, 1, 0, 0, 0, .5f, 0, .5f, 0, 1, 0, 1, 0, .5f, 0, -.5f, 0, 1, 0, 1,
				1, -.5f, 0, -.5f, 0, 1, 0, 0, 1 }, { 0, 1, 2, 0, 2, 3 } };
	}

	static float[][] cube() {
		// Each face: normal, then two in-plane axes u and v with u × v = normal.
		float[][] faces = { { 0, 0, 1, 1, 0, 0, 0, 1, 0 }, { 0, 0, -1, -1, 0, 0, 0, 1, 0 },
				{ 1, 0, 0, 0, 0, -1, 0, 1, 0 }, { -1, 0, 0, 0, 0, 1, 0, 1, 0 }, { 0, 1, 0, 1, 0, 0, 0, 0, -1 },
				{ 0, -1, 0, 1, 0, 0, 0, 0, 1 } };
		float[] v = new float[6 * 4 * 8];
		float[] idx = new float[36];
		int p = 0, q = 0;
		float[][] corners = { { -1, -1 }, { 1, -1 }, { 1, 1 }, { -1, 1 } };
		for (int f = 0; f < 6; f++) {
			float[] F = faces[f];
			for (float[] c : corners) {
				for (int k = 0; k < 3; k++)
					v[p++] = .5f * F[k] + .5f * c[0] * F[3 + k] + .5f * c[1] * F[6 + k];
				v[p++] = F[0];
				v[p++] = F[1];
				v[p++] = F[2];
				v[p++] = (c[0] + 1) / 2;
				v[p++] = (c[1] + 1) / 2;
			}
			int b = f * 4;
			float[] tri = { b, b + 1, b + 2, b, b + 2, b + 3 };
			for (float t : tri)
				idx[q++] = t;
		}
		return new float[][] { v, idx };
	}

	static float[][] sphere(int segments) {
		int rings = Math.max(2, segments / 2);
		float[] v = new float[(rings + 1) * (segments + 1) * 8];
		float[] idx = new float[rings * segments * 6];
		int p = 0;
		for (int r = 0; r <= rings; r++) {
			double phi = Math.PI * r / rings;
			for (int s = 0; s <= segments; s++) {
				double theta = 2 * Math.PI * s / segments;
				float x = (float) (Math.sin(phi) * Math.sin(theta));
				float y = (float) Math.cos(phi);
				float z = (float) (Math.sin(phi) * Math.cos(theta));
				v[p++] = x * .5f;
				v[p++] = y * .5f;
				v[p++] = z * .5f;
				v[p++] = x;
				v[p++] = y;
				v[p++] = z;
				v[p++] = (float) s / segments;
				v[p++] = 1f - (float) r / rings;
			}
		}
		int q = 0;
		for (int r = 0; r < rings; r++)
			for (int s = 0; s < segments; s++) {
				int a = r * (segments + 1) + s, b = a + segments + 1;
				idx[q++] = a;
				idx[q++] = b;
				idx[q++] = a + 1;
				idx[q++] = a + 1;
				idx[q++] = b;
				idx[q++] = b + 1;
			}
		return new float[][] { v, idx };
	}
}
