package com.jinteractive.render.vulkan;

/**
 * A texture as seen by the recorder. The recorder decides size, format and
 * pixel uploads; the renderer lazily creates and owns the GPU objects (the
 * fields marked "render thread").
 */
final class TextureRef {
	/** Memory layout B,G,R,A bytes (Java int ARGB on little endian). */
	static final int FORMAT_BGRA = 0;
	/** Memory layout R,G,B,A bytes. */
	static final int FORMAT_RGBA = 1;
	/** One byte per pixel. */
	static final int FORMAT_R8 = 2;

	/** Channels used as stored. */
	static final int SWIZZLE_IDENTITY = 0;
	/** Alpha forced to one (opaque images with an undefined alpha byte). */
	static final int SWIZZLE_OPAQUE = 1;
	/** Bytes are A,B,G,R (TYPE_4BYTE_ABGR) uploaded as RGBA. */
	static final int SWIZZLE_ABGR = 2;
	/** Single channel gray, alpha one. */
	static final int SWIZZLE_GRAY = 3;

	private static int nextId = 1;

	final int id;
	final int width, height;
	final int format;
	final int swizzle;
	/** True if colour channels are already multiplied by alpha. */
	final boolean premultiplied;
	/** Destroyed by the renderer after the frame that released it. */
	volatile boolean released;
	/** Debug label. */
	final String label;

	// ---- render thread
	long image, memory, view;
	/** One descriptor set per sampler mode, created on demand. */
	final long[] descriptorSets = new long[VulkanRenderer.SAMPLER_COUNT];
	/** False until the first upload transitions the image out of UNDEFINED. */
	boolean initialized;
	boolean destroyed;

	TextureRef(int width, int height, int format, int swizzle, boolean premultiplied, String label) {
		synchronized (TextureRef.class) {
			this.id = nextId++;
		}
		this.width = width;
		this.height = height;
		this.format = format;
		this.swizzle = swizzle;
		this.premultiplied = premultiplied;
		this.label = label;
	}

	int bytesPerPixel() {
		return format == FORMAT_R8 ? 1 : 4;
	}

	@Override
	public String toString() {
		return "TextureRef#" + id + "[" + label + " " + width + "x" + height + "]";
	}
}
