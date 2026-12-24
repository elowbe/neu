package com.loom.gpu;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_BGRA;
import static org.lwjgl.opengl.GL12.GL_UNSIGNED_INT_8_8_8_8_REV;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER;
import static org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER_BINDING;
import static org.lwjgl.opengl.GL30.*;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.lwjgl.system.MemoryUtil;

/** Owned by one canvas OpenGL worker. Never passes a mapped GL pointer across threads. */
final class CanvasReadback implements AutoCloseable {
	boolean pipelined;
	volatile boolean delayed;
	private final int[] buffers = new int[2];
	private int width, height, next;
	private boolean lastOpaque, failed;
	private IntBuffer direct;

	BufferedImage read(RenderTarget screen, BufferedImage reuse, boolean opaque) {
		int w = screen.getWidth(), h = screen.getHeight();
		int count = Math.multiplyExact(w, h);
		int type = opaque ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB;
		BufferedImage image = reuse != null && reuse.getWidth() == w && reuse.getHeight() == h && reuse.getType() == type
				? reuse : new BufferedImage(w, h, type);
		int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();

		// Raw GL scripts may leave their own readback state in this context.
		int pack = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
		int readFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
		int alignment = glGetInteger(GL_PACK_ALIGNMENT), stride = glGetInteger(GL_PACK_ROW_LENGTH);
		int rows = glGetInteger(GL_PACK_SKIP_ROWS), cols = glGetInteger(GL_PACK_SKIP_PIXELS);
		int swap = glGetInteger(GL_PACK_SWAP_BYTES);
		glBindFramebuffer(GL_READ_FRAMEBUFFER, screen.fbo);
		int source = glGetInteger(GL_READ_BUFFER);
		try {
			// GL_READ_BUFFER belongs to the framebuffer. A depth-only pass may
			// have left it at GL_NONE, even after rebinding the canvas.
			if (source != GL_COLOR_ATTACHMENT0)
				glReadBuffer(GL_COLOR_ATTACHMENT0);
			glPixelStorei(GL_PACK_ALIGNMENT, 4);
			glPixelStorei(GL_PACK_ROW_LENGTH, 0);
			glPixelStorei(GL_PACK_SKIP_ROWS, 0);
			glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
			glPixelStorei(GL_PACK_SWAP_BYTES, GL_FALSE);
			if (pipelined && !failed) {
				if (transfer(w, h, opaque, pixels))
					return image;
				// A failed allocation, map or unmap must never publish stale pixels.
				failed = true;
			}
			if (buffers[0] != 0)
				deleteBuffers();
			glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
			if (direct == null || direct.capacity() < count) {
				IntBuffer replacement = MemoryUtil.memAllocInt(count);
				if (direct != null)
					MemoryUtil.memFree(direct);
				direct = replacement;
			}
			glReadPixels(0, 0, w, h, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, direct);
			copyRows(direct, pixels, w, h);
			delayed = false;
			return image;
		} finally {
			if (source != GL_COLOR_ATTACHMENT0)
				glReadBuffer(source);
			if (readFbo != screen.fbo)
				glBindFramebuffer(GL_READ_FRAMEBUFFER, readFbo);
			glBindBuffer(GL_PIXEL_PACK_BUFFER, pack);
			glPixelStorei(GL_PACK_ALIGNMENT, alignment);
			glPixelStorei(GL_PACK_ROW_LENGTH, stride);
			glPixelStorei(GL_PACK_SKIP_ROWS, rows);
			glPixelStorei(GL_PACK_SKIP_PIXELS, cols);
			glPixelStorei(GL_PACK_SWAP_BYTES, swap);
		}
	}

	private boolean transfer(int w, int h, boolean opaque, int[] pixels) {
		long bytes = (long) w * h * Integer.BYTES;
		if (bytes > Integer.MAX_VALUE)
			return false;
		boolean prime = buffers[0] == 0 || w != width || h != height || lastOpaque != opaque;
		if (prime) {
			if (buffers[0] == 0)
				glGenBuffers(buffers);
			for (int id : buffers) {
				glBindBuffer(GL_PIXEL_PACK_BUFFER, id);
				glBufferData(GL_PIXEL_PACK_BUFFER, bytes, GL_STREAM_READ);
				if (glGetBufferParameteri(GL_PIXEL_PACK_BUFFER, GL_BUFFER_SIZE) != bytes)
					return false;
			}
			width = w;
			height = h;
			lastOpaque = opaque;
		}

		glBindBuffer(GL_PIXEL_PACK_BUFFER, buffers[next]);
		glReadPixels(0, 0, w, h, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, 0L);
		glFlush();
		next ^= 1;
		// The first frame and resizes must have valid pixels immediately. After that,
		// mapping the preceding transfer waits only for that buffer's last write.
		if (!prime)
			glBindBuffer(GL_PIXEL_PACK_BUFFER, buffers[next]);
		ByteBuffer mapped = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0, bytes, GL_MAP_READ_BIT);
		if (mapped == null)
			return false;
		boolean valid;
		try {
			copyRows(mapped.asIntBuffer(), pixels, w, h);
		} finally {
			valid = glUnmapBuffer(GL_PIXEL_PACK_BUFFER);
		}
		delayed = valid && !prime;
		return valid;
	}

	private static void copyRows(IntBuffer src, int[] dst, int w, int h) {
		for (int y = 0; y < h; y++)
			src.get(y * w, dst, (h - 1 - y) * w, w);
	}

	private void deleteBuffers() {
		glDeleteBuffers(buffers);
		buffers[0] = buffers[1] = 0;
	}

	@Override
	public void close() {
		if (buffers[0] != 0)
			deleteBuffers();
		if (direct != null) {
			MemoryUtil.memFree(direct);
			direct = null;
		}
	}
}
