package com.loom.gpu;

import static org.lwjgl.opengl.GL15.*;

/**
 * Per-instance vertex data for instanced draws:
 * {@code Instances rocks = gpu.instances("offset:2 color:4", data)} then
 * {@code gpu.draw(shader, gpu.quad(), rocks)} renders one copy of the mesh per
 * instance. Instance attributes take the locations right after the mesh's own
 * (3, 4, ... for the built-in meshes) and advance once per instance. Call
 * {@link #update(Object)} each frame for moving objects.
 */
public final class Instances implements GpuResource {
	final Gpu gpu;
	final int vbo;
	final int[] components;
	final int stride;
	private int count;
	private boolean deleted;

	Instances(Gpu gpu, String layout, Object data) {
		this.gpu = gpu;
		components = Mesh.parseLayout(layout);
		int s = 0;
		for (int c : components)
			s += c;
		stride = s;
		vbo = glGenBuffers();
		update(data);
	}

	/** Replaces the instance data; the instance count is data length / floats per instance. */
	public Instances update(Object data) {
		check();
		float[] values = data == null ? new float[0] : GpuValues.floats(data);
		if (values.length % stride != 0)
			throw new IllegalArgumentException("Instance data has " + values.length + " floats, not a multiple of the "
					+ stride + " per instance the layout needs");
		count = values.length / stride;
		glBindBuffer(GL_ARRAY_BUFFER, vbo);
		glBufferData(GL_ARRAY_BUFFER, values, GL_DYNAMIC_DRAW);
		return this;
	}

	public int getCount() {
		return count;
	}

	private void check() {
		if (deleted)
			throw new IllegalStateException("Instances were deleted");
	}

	@Override
	public void delete() {
		if (!deleted) {
			gpu.checkDeleteThread();
			deleted = true;
			glDeleteBuffers(vbo);
			gpu.forget(this);
		}
	}
}
