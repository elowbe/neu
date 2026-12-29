package com.jinteractive.render.vulkan;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class TextureCacheTest {
	@Test
	void stagedFramesCoexistWithImmediateUploadsAndOrdinaryImageCaching() {
		DrawList list = new DrawList();
		TextureCache cache = new TextureCache(1024);
		BufferedImage a = new BufferedImage(3, 1, BufferedImage.TYPE_INT_RGB);
		BufferedImage b = new BufferedImage(1, 2, BufferedImage.TYPE_INT_ARGB);
		BufferedImage stamp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
		try {
			list.reset(8, 8);
			cache.beginFrame(list, 1);
			a.setRGB(2, 0, 0xff332211);
			b.setRGB(0, 1, 0x72abcdef);
			stamp.setRGB(0, 0, 0xff313233);
			TextureRef original = cache.frame(a);
			cache.get(stamp, null);
			cache.frame(b);
			assertEquals(4, list.arenaUsed);
			assertEquals(40, list.stagingBytes());
			assertEquals(16, list.uploads.get(0).arenaOffset);
			assertEquals(0, list.uploads.get(1).arenaOffset);
			assertEquals(32, list.uploads.get(2).arenaOffset);
			stamp.setRGB(0, 0, 0);
			long dst = MemoryUtil.nmemAllocChecked(list.stagingBytes());
			try {
				list.stage(dst);
				assertEquals(0xff313233, MemoryUtil.memGetInt(dst));
				assertEquals(0x332211, MemoryUtil.memGetInt(dst + 24) & 0xffffff);
				assertEquals(0x72abcdef, MemoryUtil.memGetInt(dst + 36));
			} finally {
				MemoryUtil.nmemFree(dst);
			}
			list.reset(8, 8);
			cache.beginFrame(list, 2);
			assertSame(original, cache.frame(a));
			assertEquals(1, list.uploads.size());
			assertEquals(12, list.stagingBytes());
			list.reset(8, 8);
			cache.beginFrame(list, 3);
			assertSame(original, cache.get(a, null));
			assertSame(original, cache.get(a, null));
			assertEquals(1, list.uploads.size());
			assertNull(list.uploads.getFirst().framePixels);
			a.setRGB(1, 0, 0xff113355);
			assertNotSame(original, cache.get(a, null));
		} finally {
			list.free();
		}
	}

	@Test
	void stridedSubimagesAndByteImagesUseTheNormalConversionPath() {
		DrawList list = new DrawList();
		try {
			TextureCache cache = new TextureCache(1024);
			BufferedImage source = new BufferedImage(6, 4, BufferedImage.TYPE_INT_ARGB);
			source.setRGB(3, 2, 0xff102030);
			list.reset(8, 8);
			cache.beginFrame(list, 1);
			cache.frame(source.getSubimage(2, 1, 2, 2));
			cache.frame(new BufferedImage(2, 2, BufferedImage.TYPE_3BYTE_BGR));
			assertEquals(2, list.uploads.size());
			for (DrawList.Upload upload : list.uploads)
				assertNull(upload.framePixels);
			assertEquals(0xff102030, MemoryUtil.memGetInt(list.arena + 12));
			assertEquals(list.arenaUsed, list.stagingBytes());
		} finally {
			list.free();
		}
	}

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
