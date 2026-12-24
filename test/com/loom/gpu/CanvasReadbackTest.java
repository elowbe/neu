package com.loom.gpu;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL30.*;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.loom.GLContextManager;

@Tag("external")
class CanvasReadbackTest {
	@Test
	void readsCurrentOrPrecedingFrameWithoutLeakingPackState() {
		GLContextManager.ensureContext();
		Gpu gpu = new Gpu(5, 3);
		int pack = glGenBuffers();
		try {
			// A raw GL script can have its own PBO and non-default pack state.
			glBindBuffer(GL_PIXEL_PACK_BUFFER, pack);
			glBufferData(GL_PIXEL_PACK_BUFFER, 128L, GL_STREAM_READ);
			glPixelStorei(GL_PACK_ALIGNMENT, 8);
			glPixelStorei(GL_PACK_ROW_LENGTH, 7);
			glPixelStorei(GL_PACK_SKIP_ROWS, 1);
			glPixelStorei(GL_PACK_SKIP_PIXELS, 2);
			glPixelStorei(GL_PACK_SWAP_BYTES, GL_TRUE);

			assertFalse(gpu.isPipelinedReadback());
			BufferedImage frame = draw(gpu, 5, 3, 0, null);
			assertFalse(gpu.isReadbackDelayed());
			assertEquals(0xffff0000, frame.getRGB(0, 0));
			assertEquals(0xff000000, frame.getRGB(4, 2));
			assertSame(frame, draw(gpu, 5, 3, 17, frame));
			assertEquals(0xff001100, frame.getRGB(4, 2));

			gpu.setPipelinedReadback(true);
			frame = draw(gpu, 5, 3, 32, frame);
			assertFalse(gpu.isReadbackDelayed());
			assertEquals(0xff002000, frame.getRGB(4, 2));
			frame = draw(gpu, 5, 3, 48, frame);
			assertTrue(gpu.isReadbackDelayed());
			assertEquals(0xff002000, frame.getRGB(4, 2));
			assertEquals(0xff003000, gpu.currentTarget().toImage().getRGB(4, 2));
			frame = draw(gpu, 5, 3, 64, frame);
			assertEquals(0xff003000, frame.getRGB(4, 2));

			frame = draw(gpu, 7, 4, 80, frame);
			assertFalse(gpu.isReadbackDelayed());
			assertEquals(0xffff0000, frame.getRGB(6, 0));
			assertEquals(0xff005000, frame.getRGB(6, 3));
			gpu.setOpaque(false);
			frame = draw(gpu, 7, 4, 96, frame);
			assertFalse(gpu.isReadbackDelayed());
			assertEquals(0x80ff0000, frame.getRGB(0, 0));
			assertEquals(0x40006000, frame.getRGB(6, 3));
			frame = draw(gpu, 7, 4, 112, frame);
			assertTrue(gpu.isReadbackDelayed());
			assertEquals(0x40006000, frame.getRGB(6, 3));

			gpu.setPipelinedReadback(false);
			frame = draw(gpu, 7, 4, 128, frame);
			assertFalse(gpu.isReadbackDelayed());
			assertEquals(0x40008000, frame.getRGB(6, 3));
			// glReadBuffer is local to each framebuffer. Leave the screen
			// disabled and a different framebuffer bound for reading.
			RenderTarget screen = gpu.currentTarget();
			RenderTarget other = gpu.target(2, 2);
			glReadBuffer(GL_NONE);
			glBindFramebuffer(GL_READ_FRAMEBUFFER, other.getFramebuffer());
			gpu.setPipelinedReadback(true);
			frame = gpu.readScreen(frame);
			assertFalse(gpu.isReadbackDelayed());
			assertEquals(0x40008000, frame.getRGB(6, 3));
			assertEquals(other.getFramebuffer(), glGetInteger(GL_READ_FRAMEBUFFER_BINDING));
			assertEquals(screen.getFramebuffer(), glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
			assertEquals(GL_COLOR_ATTACHMENT0, glGetInteger(GL_READ_BUFFER));
			glBindFramebuffer(GL_READ_FRAMEBUFFER, screen.getFramebuffer());
			assertEquals(GL_NONE, glGetInteger(GL_READ_BUFFER));
			glReadBuffer(GL_COLOR_ATTACHMENT0);
			assertEquals(pack, glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
			assertEquals(8, glGetInteger(GL_PACK_ALIGNMENT));
			assertEquals(7, glGetInteger(GL_PACK_ROW_LENGTH));
			assertEquals(1, glGetInteger(GL_PACK_SKIP_ROWS));
			assertEquals(2, glGetInteger(GL_PACK_SKIP_PIXELS));
			assertEquals(GL_TRUE, glGetInteger(GL_PACK_SWAP_BYTES));
			assertNull(gpu.drainErrors());
		} finally {
			glDeleteBuffers(pack);
			gpu.dispose();
			GLContextManager.cleanupThread();
			GLContextManager.cleanupAll();
		}
	}

	private BufferedImage draw(Gpu gpu, int w, int h, int green, BufferedImage reuse) {
		gpu.beginFrame(w, h, 0, 0, 0, 0, false);
		gpu.clear(0, green / 255d, 0, 64d / 255);
		glEnable(GL_SCISSOR_TEST);
		glScissor(0, h - 1, w, 1);
		gpu.clear(1, 0, 0, 128d / 255);
		glDisable(GL_SCISSOR_TEST);
		gpu.endFrame();
		return gpu.readScreen(reuse);
	}
}
