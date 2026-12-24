package com.jinteractive.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.AlphaComposite;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

import org.junit.jupiter.api.Test;

class CanvasFrameTest {
	@Test
	void java2dDrawsOpaqueAndTransparentFramesWithTheCurrentTransformAndClip() {
		BufferedImage canvas = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
		BufferedImage frame = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
		int[] pixels = ((DataBufferInt) frame.getRaster().getDataBuffer()).getData();
		pixels[0] = 0x00112233; // The shader's alpha is ignored on opaque canvases.
		pixels[1] = 0x40445566;
		JGraphics2D g = JGraphics2D.of(canvas.createGraphics());
		try {
			g.translate(1, 1);
			g.clipRect(1, 0, 3, 2);
			g.drawFrame(frame, 0, 0, 4, 1);
			assertEquals(0, canvas.getRGB(1, 1));
			assertEquals(0xff112233, canvas.getRGB(2, 1));
			assertEquals(0xff445566, canvas.getRGB(4, 1));
			BufferedImage transparent = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
			transparent.setRGB(0, 0, 0x4080ff00);
			g.setComposite(AlphaComposite.Src);
			g.drawFrame(transparent, 1, 1, 1, 1);
			assertEquals(0x4080ff00, canvas.getRGB(2, 2));
		} finally {
			g.dispose();
		}
	}
}
