package com.loom.gpu;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_BGRA;
import static org.lwjgl.opengl.GL12.GL_UNSIGNED_INT_8_8_8_8_REV;
import static org.lwjgl.opengl.GL30.*;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.IntBuffer;

import org.lwjgl.system.MemoryUtil;

/**
 * An offscreen framebuffer: a color {@link Texture} plus a depth buffer. Render
 * into it with {@code gpu.into(target) { ... }} or {@code gpu.pass(shader, target)},
 * then sample {@code target.texture} (or pass the target itself to
 * {@code shader.set}) in a later draw: shadow maps, post-processing, mirrors,
 * multi-pass simulations.
 */
public final class RenderTarget implements GpuResource {
	final Gpu gpu;
	final int fbo;
	private final int depth;
	private final Texture texture;
	private boolean deleted;

	RenderTarget(Gpu gpu, int width, int height, boolean floating) {
		this.gpu = gpu;
		texture = new Texture(gpu, width, height, floating);
		depth = glGenRenderbuffers();
		fbo = glGenFramebuffers();
		attach();
	}

	private void attach() {
		glBindRenderbuffer(GL_RENDERBUFFER, depth);
		glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, texture.getWidth(), texture.getHeight());
		glBindFramebuffer(GL_FRAMEBUFFER, fbo);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture.id, 0);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth);
		int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		gpu.rebindCurrent();
		if (status != GL_FRAMEBUFFER_COMPLETE)
			throw new IllegalStateException("Render target is incomplete (status 0x" + Integer.toHexString(status)
					+ ")" + (texture.floating ? "; float targets may be unsupported on this GPU" : ""));
	}

	public Texture getTexture() {
		return texture;
	}

	public int getWidth() {
		return texture.getWidth();
	}

	public int getHeight() {
		return texture.getHeight();
	}

	/** The OpenGL framebuffer name, for raw GL calls. */
	public int getFramebuffer() {
		return fbo;
	}

	/** Reallocates the target if its size differs (its contents are then undefined). */
	public RenderTarget resize(int width, int height) {
		check();
		if (width != getWidth() || height != getHeight()) {
			texture.resize(width, height);
			attach();
		}
		return this;
	}

	/** Reads the target back to the CPU (slow: for picking or saving, not every frame). */
	public BufferedImage toImage() {
		return read(null, true);
	}

	BufferedImage read(BufferedImage reuse, boolean opaque) {
		check();
		int w = getWidth(), h = getHeight();
		BufferedImage image = reuse != null && reuse.getWidth() == w && reuse.getHeight() == h ? reuse
				: new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		IntBuffer buffer = MemoryUtil.memAllocInt(w * h);
		try {
			glBindFramebuffer(GL_FRAMEBUFFER, fbo);
			glPixelStorei(GL_PACK_ALIGNMENT, 4);
			glReadPixels(0, 0, w, h, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, buffer);
			gpu.rebindCurrent();
			for (int y = 0; y < h; y++)
				buffer.get(y * w, pixels, (h - 1 - y) * w, w);
		} finally {
			MemoryUtil.memFree(buffer);
		}
		if (opaque)
			for (int i = 0; i < pixels.length; i++)
				pixels[i] |= 0xFF000000;
		return image;
	}

	private void check() {
		if (deleted)
			throw new IllegalStateException("Render target was deleted");
	}

	@Override
	public void delete() {
		if (!deleted) {
			deleted = true;
			glDeleteFramebuffers(fbo);
			glDeleteRenderbuffers(depth);
			texture.delete();
			gpu.forget(this);
		}
	}
}
