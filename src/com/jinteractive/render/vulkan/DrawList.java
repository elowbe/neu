package com.jinteractive.render.vulkan;

import static org.lwjgl.system.MemoryUtil.*;

import java.util.ArrayList;

/**
 * One recorded frame: a vertex stream, a list of batched draw commands and the
 * texture uploads they depend on. Filled on the painting thread, consumed by
 * {@link VulkanRenderer} on the render thread.
 * <p>
 * Vertices are 20 bytes: {@code float x, y} in framebuffer pixels,
 * {@code float u, v}, and a premultiplied RGBA8 colour.
 */
final class DrawList {
	static final int VERTEX_SIZE = 20;

	// ---- command layout (ints per command)
	static final int C_PIPELINE = 0;
	static final int C_SAMPLER = 1;
	static final int C_TEXFLAGS = 2;
	static final int C_SX = 3, C_SY = 4, C_SW = 5, C_SH = 6;
	static final int C_STENCIL_REF = 7;
	static final int C_COMPARE_MASK = 8;
	static final int C_WRITE_MASK = 9;
	static final int C_FIRST = 10;
	static final int C_COUNT = 11;
	static final int CMD_INTS = 12;

	// ---- vertex memory
	long vertices = NULL;
	long vertexCapacity;
	int vertexCount;

	// ---- commands
	int[] cmds = new int[CMD_INTS * 256];
	TextureRef[] cmdTextures = new TextureRef[256];
	int cmdCount;

	// ---- uploads (immediate snapshots in the arena, stable frames staged directly)
	final ArrayList<Upload> uploads = new ArrayList<Upload>();
	final ArrayList<TextureRef> released = new ArrayList<TextureRef>();
	long arena = NULL;
	long arenaCapacity;
	long arenaUsed;

	// ---- frame info
	int fbWidth, fbHeight;
	float clearR, clearG, clearB, clearA = 1f;

	// ---- current state (what the next vertices are drawn with)
	private int sPipeline, sSampler, sTexFlags, sSx, sSy, sSw, sSh, sRef, sCompare, sWrite;
	private TextureRef sTexture;
	private boolean stateChanged = true;

	static final class Upload {
		TextureRef texture;
		int x, y, w, h;
		long arenaOffset;
		int[] framePixels;
		/** Bytes per source row in the arena (tightly packed: w * bpp). */
		int rowBytes;
	}

	void reset(int fbWidth, int fbHeight) {
		this.fbWidth = fbWidth;
		this.fbHeight = fbHeight;
		vertexCount = 0;
		cmdCount = 0;
		java.util.Arrays.fill(cmdTextures, null);
		uploads.clear();
		released.clear();
		arenaUsed = 0;
		stateChanged = true;
		sTexture = null;
	}

	void free() {
		if (vertices != NULL) {
			nmemFree(vertices);
			vertices = NULL;
		}
		if (arena != NULL) {
			nmemFree(arena);
			arena = NULL;
		}
	}

	/** Sets the state for following vertices; a new command starts only if something differs. */
	void state(int pipeline, TextureRef texture, int sampler, int texFlags, int sx, int sy, int sw, int sh,
			int stencilRef, int compareMask, int writeMask) {
		if (!stateChanged && pipeline == sPipeline && texture == sTexture && sampler == sSampler
				&& texFlags == sTexFlags && sx == sSx && sy == sSy && sw == sSw && sh == sSh && stencilRef == sRef
				&& compareMask == sCompare && writeMask == sWrite) {
			return;
		}
		sPipeline = pipeline;
		sTexture = texture;
		sSampler = sampler;
		sTexFlags = texFlags;
		sSx = sx;
		sSy = sy;
		sSw = sw;
		sSh = sh;
		sRef = stencilRef;
		sCompare = compareMask;
		sWrite = writeMask;
		stateChanged = true;
	}

	/** Forces the next vertices into a fresh command (used between dependent stencil passes). */
	void breakBatch() {
		stateChanged = true;
	}

	/** Reserves room for {@code n} vertices and returns the address of the first. */
	long reserve(int n) {
		long need = (long) (vertexCount + n) * VERTEX_SIZE;
		if (need > vertexCapacity) {
			long cap = Math.max(need, Math.max(1 << 20, vertexCapacity * 2));
			vertices = nmemRealloc(vertices, cap);
			if (vertices == NULL) {
				throw new OutOfMemoryError("vertex buffer");
			}
			vertexCapacity = cap;
		}
		if (stateChanged) {
			openCommand();
		}
		long addr = vertices + (long) vertexCount * VERTEX_SIZE;
		vertexCount += n;
		cmds[(cmdCount - 1) * CMD_INTS + C_COUNT] += n;
		return addr;
	}

	private void openCommand() {
		stateChanged = false;
		if (cmdCount * CMD_INTS + CMD_INTS > cmds.length) {
			cmds = java.util.Arrays.copyOf(cmds, cmds.length * 2);
			cmdTextures = java.util.Arrays.copyOf(cmdTextures, cmdTextures.length * 2);
		}
		int o = cmdCount * CMD_INTS;
		cmds[o + C_PIPELINE] = sPipeline;
		cmds[o + C_SAMPLER] = sSampler;
		cmds[o + C_TEXFLAGS] = sTexFlags;
		cmds[o + C_SX] = sSx;
		cmds[o + C_SY] = sSy;
		cmds[o + C_SW] = sSw;
		cmds[o + C_SH] = sSh;
		cmds[o + C_STENCIL_REF] = sRef;
		cmds[o + C_COMPARE_MASK] = sCompare;
		cmds[o + C_WRITE_MASK] = sWrite;
		cmds[o + C_FIRST] = vertexCount;
		cmds[o + C_COUNT] = 0;
		cmdTextures[cmdCount] = sTexture;
		cmdCount++;
	}

	static void put(long addr, float x, float y, float u, float v, int rgba) {
		memPutFloat(addr, x);
		memPutFloat(addr + 4, y);
		memPutFloat(addr + 8, u);
		memPutFloat(addr + 12, v);
		memPutInt(addr + 16, rgba);
	}

	/** Allocates {@code bytes} of upload memory, 16 byte aligned; returns the arena offset. */
	long arenaAlloc(long bytes) {
		long offset = (arenaUsed + 15) & ~15L;
		long need = offset + bytes;
		if (need > arenaCapacity) {
			long cap = Math.max(need, Math.max(4L << 20, arenaCapacity * 2));
			arena = nmemRealloc(arena, cap);
			if (arena == NULL) {
				throw new OutOfMemoryError("upload arena");
			}
			arenaCapacity = cap;
		}
		arenaUsed = need;
		return offset;
	}

	Upload addUpload(TextureRef tex, int x, int y, int w, int h) {
		Upload u = new Upload();
		u.texture = tex;
		u.x = x;
		u.y = y;
		u.w = w;
		u.h = h;
		u.rowBytes = w * tex.bytesPerPixel();
		u.arenaOffset = arenaAlloc((long) u.rowBytes * h);
		uploads.add(u);
		return u;
	}

	/** The canvas double-buffers its pixels and keeps the published array stable until submission. */
	void addFrame(TextureRef tex, int[] pixels) {
		Upload u = new Upload();
		u.texture = tex;
		u.w = tex.width;
		u.h = tex.height;
		u.rowBytes = u.w * Integer.BYTES;
		u.framePixels = pixels;
		uploads.add(u);
	}

	/** Append streamed frames after all immediate uploads, keeping Vulkan copy offsets aligned. */
	long stagingBytes() {
		long end = arenaUsed;
		for (Upload u : uploads) {
			if (u.framePixels != null) {
				u.arenaOffset = (end + 15) & ~15L;
				end = u.arenaOffset + (long) u.rowBytes * u.h;
			}
		}
		return end;
	}

	void stage(long dst) {
		if (arenaUsed > 0)
			memCopy(arena, dst, arenaUsed);
		for (Upload u : uploads) {
			if (u.framePixels != null)
				memIntBuffer(dst + u.arenaOffset, u.w * u.h).put(u.framePixels, 0, u.w * u.h);
		}
	}
}
