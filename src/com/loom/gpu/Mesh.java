package com.loom.gpu;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.glDisableVertexAttribArray;
import static org.lwjgl.opengl.GL20.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20.glVertexAttribPointer;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL30.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30.glGenVertexArrays;
import static org.lwjgl.opengl.GL31.glDrawArraysInstanced;
import static org.lwjgl.opengl.GL31.glDrawElementsInstanced;
import static org.lwjgl.opengl.GL33.glVertexAttribDivisor;
import static org.lwjgl.opengl.GL40.*;

import java.util.Locale;

/**
 * Vertex data on the GPU. The layout names each attribute with its component
 * count, e.g. {@code "position:3 normal:3 uv:2"}; attribute i is bound to
 * {@code layout(location = i)} in the vertex shader. Draw it many times in one
 * call with {@link Instances} (sprites, particles, crowds of cubes).
 */
public final class Mesh implements GpuResource {
	final Gpu gpu;
	private final int vao, vbo;
	private int ebo;
	private final int[] components;
	private final int stride;
	private int vertexCount, indexCount;
	private int mode = GL_TRIANGLES;
	/** Bounding box of the first attribute (positions): minX, minY, minZ, maxX, maxY, maxZ. */
	private final float[] bounds = new float[6];
	private boolean deleted;

	Mesh(Gpu gpu, String layout, float[] vertices, int[] indices) {
		this.gpu = gpu;
		components = parseLayout(layout);
		int s = 0;
		for (int c : components)
			s += c;
		stride = s;
		vao = glGenVertexArrays();
		vbo = glGenBuffers();
		glBindVertexArray(vao);
		glBindBuffer(GL_ARRAY_BUFFER, vbo);
		int offset = 0;
		for (int i = 0; i < components.length; i++) {
			glEnableVertexAttribArray(i);
			glVertexAttribPointer(i, components[i], GL_FLOAT, false, stride * 4, offset * 4L);
			offset += components[i];
		}
		glBindVertexArray(0);
		update(vertices, indices);
	}

	static int[] parseLayout(String layout) {
		if (layout == null || layout.isBlank())
			throw new IllegalArgumentException("Mesh layout is empty; use e.g. \"position:3 normal:3 uv:2\"");
		String[] tokens = layout.trim().split("[\\s,;]+");
		int[] result = new int[tokens.length];
		for (int i = 0; i < tokens.length; i++) {
			String t = tokens[i].toLowerCase(Locale.ROOT);
			int end = t.length();
			while (end > 0 && Character.isDigit(t.charAt(end - 1)))
				end--;
			if (end == t.length())
				throw new IllegalArgumentException("Mesh layout token '" + tokens[i]
						+ "' needs a component count, e.g. position:3");
			int n = Integer.parseInt(t.substring(end));
			if (n < 1 || n > 4)
				throw new IllegalArgumentException("Mesh attribute '" + tokens[i] + "' must have 1-4 components");
			result[i] = n;
		}
		return result;
	}

	/** Replaces the vertex data (same layout). */
	public Mesh update(Object vertices) {
		return update(vertices, null);
	}

	/** Replaces the vertex data and, if given, the indices. */
	public Mesh update(Object vertices, Object indices) {
		check();
		float[] data = GpuValues.floats(vertices);
		if (data.length % stride != 0)
			throw new IllegalArgumentException("Mesh data has " + data.length + " floats, not a multiple of the "
					+ stride + " per vertex the layout needs");
		vertexCount = data.length / stride;
		measure(data);
		glBindBuffer(GL_ARRAY_BUFFER, vbo);
		glBufferData(GL_ARRAY_BUFFER, data, GL_DYNAMIC_DRAW);
		if (indices != null) {
			int[] idx = GpuValues.ints(indices);
			if (ebo == 0)
				ebo = glGenBuffers();
			glBindVertexArray(vao);
			glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
			glBufferData(GL_ELEMENT_ARRAY_BUFFER, idx, GL_DYNAMIC_DRAW);
			glBindVertexArray(0);
			indexCount = idx.length;
		}
		return this;
	}

	/** Primitive type: triangles (default), lines, points, triangle_strip, triangle_fan, line_strip, line_loop. */
	public Mesh mode(String name) {
		mode = switch (name.toLowerCase(Locale.ROOT).replace("-", "_")) {
		case "triangles" -> GL_TRIANGLES;
		case "lines" -> GL_LINES;
		case "points" -> GL_POINTS;
		case "triangle_strip", "strip" -> GL_TRIANGLE_STRIP;
		case "triangle_fan", "fan" -> GL_TRIANGLE_FAN;
		case "line_strip" -> GL_LINE_STRIP;
		case "line_loop" -> GL_LINE_LOOP;
		default -> throw new IllegalArgumentException("Unknown mesh mode '" + name + "'");
		};
		return this;
	}

	private void measure(float[] data) {
		java.util.Arrays.fill(bounds, 0, 3, Float.POSITIVE_INFINITY);
		java.util.Arrays.fill(bounds, 3, 6, Float.NEGATIVE_INFINITY);
		int n = Math.min(3, components[0]);
		for (int v = 0; v < vertexCount; v++)
			for (int k = 0; k < 3; k++) {
				float x = k < n ? data[v * stride + k] : 0;
				bounds[k] = Math.min(bounds[k], x);
				bounds[k + 3] = Math.max(bounds[k + 3], x);
			}
		if (vertexCount == 0)
			java.util.Arrays.fill(bounds, 0);
	}

	/** Bounding box of the positions (first attribute): {minX, minY, minZ, maxX, maxY, maxZ}. */
	public float[] getBounds() {
		return bounds.clone();
	}

	/** Components per attribute, in location order (e.g. [3, 3, 2] for "position:3 normal:3 uv:2"). */
	int[] components() {
		return components;
	}

	/** Triangles drawn per call (0 for line and point meshes counts as vertices / 3). */
	int triangleCount() {
		return (indexCount > 0 ? indexCount : vertexCount) / 3;
	}

	public int getVertexCount() {
		return vertexCount;
	}

	/** Draws this mesh with the shader into the current target. */
	public void draw(Shader shader) {
		gpu.draw(shader, this);
	}

	public void draw(Shader shader, int instances) {
		gpu.draw(shader, this, instances);
	}

	public void draw(Shader shader, Instances instances) {
		gpu.draw(shader, this, instances);
	}

	/** Draws with per-instance attributes bound after this mesh's own locations. */
	void render(Instances instances, boolean patches) {
		checkDraw(patches);
		if (instances.getCount() == 0)
			return;
		glBindVertexArray(vao);
		glBindBuffer(GL_ARRAY_BUFFER, instances.vbo);
		int offset = 0;
		for (int i = 0; i < instances.components.length; i++) {
			int location = components.length + i;
			glEnableVertexAttribArray(location);
			glVertexAttribPointer(location, instances.components[i], GL_FLOAT, false, instances.stride * 4,
					offset * 4L);
			glVertexAttribDivisor(location, 1);
			offset += instances.components[i];
		}
		drawCall(instances.getCount(), patches);
		for (int i = 0; i < instances.components.length; i++)
			glDisableVertexAttribArray(components.length + i);
		glBindVertexArray(0);
	}

	/** instances < 0: a plain draw; otherwise that many instances (gl_InstanceID). */
	void render(int instances, boolean patches) {
		checkDraw(patches);
		glBindVertexArray(vao);
		drawCall(instances, patches);
		glBindVertexArray(0);
	}

	private void drawCall(int n, boolean patches) {
		if (!patches) {
			drawPrimitive(n, mode);
			return;
		}
		int previous = glGetInteger(GL_PATCH_VERTICES);
		glPatchParameteri(GL_PATCH_VERTICES, 3);
		try {
			drawPrimitive(n, GL_PATCHES);
		} finally {
			glPatchParameteri(GL_PATCH_VERTICES, previous);
		}
	}

	private void drawPrimitive(int n, int mode) {
		if (indexCount > 0) {
			if (n >= 0)
				glDrawElementsInstanced(mode, indexCount, GL_UNSIGNED_INT, 0L, n);
			else
				glDrawElements(mode, indexCount, GL_UNSIGNED_INT, 0L);
		} else if (n >= 0) {
			glDrawArraysInstanced(mode, 0, vertexCount, n);
		} else {
			glDrawArrays(mode, 0, vertexCount);
		}
	}

	private void checkDraw(boolean patches) {
		check();
		if (patches && mode != GL_TRIANGLES)
			throw new IllegalArgumentException("Tessellation requires a triangle mesh");
	}

	private void check() {
		if (deleted)
			throw new IllegalStateException("Mesh was deleted");
	}

	@Override
	public void delete() {
		if (!deleted) {
			gpu.checkDeleteThread();
			deleted = true;
			glDeleteVertexArrays(vao);
			glDeleteBuffers(vbo);
			if (ebo != 0)
				glDeleteBuffers(ebo);
			gpu.forget(this);
		}
	}
}
