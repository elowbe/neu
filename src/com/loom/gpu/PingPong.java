package com.loom.gpu;

/**
 * Two render targets for iterative GPU simulations (fluids, cellular automata,
 * particles stored in textures): read the previous state from {@link #getRead()},
 * write the next into {@link #getWrite()}, then {@link #swap()}.
 *
 * <pre>
 * step.set("uState", sim.read)
 * gpu.pass(step, sim.write)
 * sim.swap()
 * </pre>
 */
public final class PingPong {
	private RenderTarget read, write;

	PingPong(RenderTarget a, RenderTarget b) {
		read = a;
		write = b;
	}

	public RenderTarget getRead() {
		return read;
	}

	public RenderTarget getWrite() {
		return write;
	}

	/** The latest state's texture (same as read.texture). */
	public Texture getTexture() {
		return read.getTexture();
	}

	public PingPong swap() {
		RenderTarget t = read;
		read = write;
		write = t;
		return this;
	}

	public int getWidth() {
		return read.getWidth();
	}

	public int getHeight() {
		return read.getHeight();
	}

	public void delete() {
		read.delete();
		write.delete();
	}
}
