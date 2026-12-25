package com.loom.gpu;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_BGRA;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL12.GL_UNSIGNED_INT_8_8_8_8_REV;
import static org.lwjgl.opengl.GL14.GL_MIRRORED_REPEAT;
import static org.lwjgl.opengl.GL30.GL_RGBA32F;

import java.awt.image.BufferedImage;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.lwjgl.system.MemoryUtil;

/**
 * A 2D GPU texture owned by a {@link Gpu}. Images are uploaded so that uv (0,0)
 * is the image's bottom-left corner and (1,1) its top-right, matching
 * {@code uv} in fullscreen shaders, so {@code texture(tex, uv)} shows the image
 * upright. Float textures (RGBA32F) hold simulation state such as positions or
 * velocities. Filter and wrap setters return the texture for chaining:
 * {@code gpu.texture(img).nearest().repeat()}.
 */
public final class Texture implements GpuResource {
	final Gpu gpu;
	final int id;
	final boolean floating;
	private int width, height;
	private boolean deleted, mipmapped;
	boolean premultiplied;

	Texture(Gpu gpu, int width, int height, boolean floating) {
		this.gpu = gpu;
		this.floating = floating;
		this.id = glGenTextures();
		allocate(width, height);
		filter(floating ? GL_NEAREST : GL_LINEAR);
		wrap(GL_CLAMP_TO_EDGE);
	}

	private void allocate(int w, int h) {
		if (w <= 0 || h <= 0)
			throw new IllegalArgumentException("Texture size must be positive, got " + w + "x" + h);
		width = w;
		height = h;
		glBindTexture(GL_TEXTURE_2D, id);
		if (floating)
			glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, w, h, 0, GL_RGBA, GL_FLOAT, (FloatBuffer) null);
		else
			glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (IntBuffer) null);
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public boolean isFloating() {
		return floating;
	}

	/** The OpenGL texture name, for raw GL calls. */
	public int getId() {
		return id;
	}

	/** Uploads an image, resizing the texture to match it. */
	public Texture update(BufferedImage image) {
		check();
		if (image == null)
			throw new IllegalArgumentException("Texture.update: image is null");
		int w = image.getWidth(), h = image.getHeight();
		if (w != width || h != height)
			allocate(w, h);
		IntBuffer pixels = MemoryUtil.memAllocInt(w * h);
		try {
			int[] row = new int[w];
			for (int y = 0; y < h; y++) {
				image.getRGB(0, y, w, 1, row, 0, w);
				if (premultiplied) {
					for (int x = 0; x < w; x++) {
						int p = row[x], a = p >>> 24;
						if (a != 255)
							row[x] = a << 24 | (((p >> 16 & 255) * a + 127) / 255) << 16
									| (((p >> 8 & 255) * a + 127) / 255) << 8 | ((p & 255) * a + 127) / 255;
					}
				}
				pixels.put((h - 1 - y) * w, row);
			}
			glBindTexture(GL_TEXTURE_2D, id);
			glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
			if (floating) {
				FloatBuffer floats = MemoryUtil.memAllocFloat(w * h * 4);
				try {
					for (int i = 0; i < w * h; i++) {
						int p = pixels.get(i);
						floats.put(((p >> 16) & 255) / 255f).put(((p >> 8) & 255) / 255f).put((p & 255) / 255f)
								.put(((p >>> 24) & 255) / 255f);
					}
					floats.flip();
					glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_FLOAT, floats);
				} finally {
					MemoryUtil.memFree(floats);
				}
			} else {
				glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
			}
		} finally {
			MemoryUtil.memFree(pixels);
		}
		if (mipmapped)
			org.lwjgl.opengl.GL30.glGenerateMipmap(GL_TEXTURE_2D);
		return this;
	}

	/**
	 * Uploads raw RGBA values, 4 per texel, rows from the bottom (v = 0) up. For
	 * 8-bit textures values are 0..1. Accepts float[], double[], int[] or a
	 * List of numbers.
	 */
	public Texture update(Object rgba) {
		if (rgba instanceof BufferedImage)
			return update((BufferedImage) rgba);
		check();
		float[] data = GpuValues.floats(rgba);
		if (data.length < width * height * 4)
			throw new IllegalArgumentException("Texture.update needs " + (width * height * 4) + " floats (" + width
					+ "x" + height + " RGBA), got " + data.length);
		FloatBuffer buffer = MemoryUtil.memAllocFloat(width * height * 4);
		try {
			buffer.put(data, 0, width * height * 4).flip();
			glBindTexture(GL_TEXTURE_2D, id);
			glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_FLOAT, buffer);
		} finally {
			MemoryUtil.memFree(buffer);
		}
		if (mipmapped)
			org.lwjgl.opengl.GL30.glGenerateMipmap(GL_TEXTURE_2D);
		return this;
	}

	/** Trilinear minification for artwork displayed at many sizes. */
	public Texture mipmap() {
		filter(GL_LINEAR);
		org.lwjgl.opengl.GL30.glGenerateMipmap(GL_TEXTURE_2D);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
		mipmapped = true;
		return this;
	}

	public Texture nearest() {
		return filter(GL_NEAREST);
	}

	public Texture linear() {
		return filter(GL_LINEAR);
	}

	public Texture repeat() {
		return wrap(GL_REPEAT);
	}

	public Texture clamp() {
		return wrap(GL_CLAMP_TO_EDGE);
	}

	public Texture mirror() {
		return wrap(GL_MIRRORED_REPEAT);
	}

	private Texture filter(int mode) {
		mipmapped = false;
		check();
		glBindTexture(GL_TEXTURE_2D, id);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, mode);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, mode);
		return this;
	}

	private Texture wrap(int mode) {
		check();
		glBindTexture(GL_TEXTURE_2D, id);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, mode);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, mode);
		return this;
	}

	private void check() {
		if (deleted)
			throw new IllegalStateException("Texture was deleted");
	}

	void resize(int w, int h) {
		if (w != width || h != height)
			allocate(w, h);
	}

	@Override
	public void delete() {
		if (!deleted) {
			gpu.checkDeleteThread();
			deleted = true;
			glDeleteTextures(id);
			gpu.forget(this);
		}
	}
}
