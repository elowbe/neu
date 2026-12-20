package com.jinteractive.render.vulkan;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

class TextureCacheTest {
	@Test
	void onlyChangedPixelsRequireAnotherUploadInTheSameFrame() {
		DrawList list = new DrawList();
		try {
			for (int type : new int[] { BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_3BYTE_BGR,
					BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_USHORT_565_RGB }) {
				BufferedImage image = new BufferedImage(16, 16, type);
				TextureCache cache = new TextureCache(1024);
				list.reset(32, 32);
				cache.beginFrame(list, 1);
				TextureRef original = cache.get(image, null);
				assertSame(original, cache.get(image, null));
				assertEquals(1, list.uploads.size());
				image.setRGB(12, 8, 0xffffffff);
				assertNotSame(original, cache.get(image, null));
				assertEquals(2, list.uploads.size());
			}
		} finally {
			list.free();
		}
	}
}
