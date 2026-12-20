package com.loom.gpu;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.imageio.ImageIO;

/**
 * Loads environment images as linear RGBA floats, rows from the bottom up (the
 * way {@link Texture#update(Object)} takes them). Radiance .hdr (RGBE) files
 * keep their full range; other formats (PNG, JPEG) are decoded from sRGB.
 * Images wider than maxWidth are box-filtered down.
 */
final class HdrImage {
	final int width, height;
	final float[] rgba;

	private HdrImage(int width, int height, float[] rgba) {
		this.width = width;
		this.height = height;
		this.rgba = rgba;
	}

	static HdrImage load(String pathOrUrl, int maxWidth) throws IOException {
		byte[] bytes;
		if (pathOrUrl.matches("(?i)https?://.*")) {
			try (InputStream in = URI.create(pathOrUrl).toURL().openStream()) {
				bytes = in.readAllBytes();
			}
		} else {
			bytes = Files.readAllBytes(new File(pathOrUrl).toPath());
		}
		HdrImage image = isRadiance(bytes) ? radiance(bytes) : ldr(bytes);
		while (image.width > maxWidth && image.width > 1 && image.height > 1)
			image = image.half();
		return image;
	}

	private static boolean isRadiance(byte[] b) {
		String head = new String(b, 0, Math.min(b.length, 10), StandardCharsets.ISO_8859_1);
		return head.startsWith("#?RADIANCE") || head.startsWith("#?RGBE");
	}

	private static HdrImage ldr(byte[] bytes) throws IOException {
		java.awt.image.BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
		if (img == null)
			throw new IOException("not an image (use .hdr, .png or .jpg)");
		int w = img.getWidth(), h = img.getHeight();
		float[] lut = new float[256];
		for (int i = 0; i < 256; i++)
			lut[i] = Model.Part.srgbToLinear(i / 255f);
		float[] out = new float[w * h * 4];
		int[] row = new int[w];
		for (int y = 0; y < h; y++) {
			img.getRGB(0, y, w, 1, row, 0, w);
			int o = (h - 1 - y) * w * 4;
			for (int x = 0; x < w; x++, o += 4) {
				int p = row[x];
				out[o] = lut[p >> 16 & 255];
				out[o + 1] = lut[p >> 8 & 255];
				out[o + 2] = lut[p & 255];
				out[o + 3] = 1;
			}
		}
		return new HdrImage(w, h, out);
	}

	/** Radiance RGBE, flat or new-style run-length encoded, -Y +X orientation. */
	private static HdrImage radiance(byte[] b) throws IOException {
		int pos = 0;
		int w = -1, h = -1;
		boolean flipX = false, bottomUp = false;
		while (pos < b.length) {
			int end = pos;
			while (end < b.length && b[end] != '\n')
				end++;
			String line = new String(b, pos, end - pos, StandardCharsets.ISO_8859_1).trim();
			pos = end + 1;
			if (line.startsWith("FORMAT=") && !line.contains("32-bit_rle_rgbe"))
				throw new IOException("Only RGBE .hdr files are supported (" + line + ")");
			String[] t = line.split("\\s+");
			if (t.length == 4 && (t[0].endsWith("Y")) && t[2].endsWith("X")) {
				h = Integer.parseInt(t[1]);
				w = Integer.parseInt(t[3]);
				bottomUp = t[0].startsWith("+");
				flipX = t[2].startsWith("-");
				break;
			}
		}
		if (w <= 0 || h <= 0)
			throw new IOException("Missing .hdr resolution line");
		float[] out = new float[w * h * 4];
		byte[] scan = new byte[w * 4];
		for (int y = 0; y < h; y++) {
			pos = scanline(b, pos, scan, w);
			int row = bottomUp ? y : h - 1 - y;
			for (int x = 0; x < w; x++) {
				int e = scan[x * 4 + 3] & 255;
				float f = e == 0 ? 0 : (float) Math.scalb(1.0, e - 136);
				int o = (row * w + (flipX ? w - 1 - x : x)) * 4;
				out[o] = (scan[x * 4] & 255) * f;
				out[o + 1] = (scan[x * 4 + 1] & 255) * f;
				out[o + 2] = (scan[x * 4 + 2] & 255) * f;
				out[o + 3] = 1;
			}
		}
		return new HdrImage(w, h, out);
	}

	private static int scanline(byte[] b, int pos, byte[] scan, int w) throws IOException {
		if (pos + 4 > b.length)
			throw new IOException("Truncated .hdr file");
		boolean rle = w >= 8 && w < 32768 && b[pos] == 2 && b[pos + 1] == 2 && (b[pos + 2] & 0x80) == 0
				&& ((b[pos + 2] & 255) << 8 | (b[pos + 3] & 255)) == w;
		if (!rle) {
			if (pos + w * 4 > b.length)
				throw new IOException("Truncated .hdr file");
			System.arraycopy(b, pos, scan, 0, w * 4);
			return pos + w * 4;
		}
		pos += 4;
		for (int c = 0; c < 4; c++) {
			int x = 0;
			while (x < w) {
				if (pos >= b.length)
					throw new IOException("Truncated .hdr file");
				int count = b[pos++] & 255;
				if (count > 128) {
					count -= 128;
					if (x + count > w || pos >= b.length)
						throw new IOException("Corrupt .hdr run");
					byte v = b[pos++];
					for (int i = 0; i < count; i++)
						scan[(x++) * 4 + c] = v;
				} else {
					if (count == 0 || x + count > w || pos + count > b.length)
						throw new IOException("Corrupt .hdr run");
					for (int i = 0; i < count; i++)
						scan[(x++) * 4 + c] = b[pos++];
				}
			}
		}
		return pos;
	}

	private HdrImage half() {
		int w = width / 2, h = height / 2;
		float[] out = new float[w * h * 4];
		for (int y = 0; y < h; y++)
			for (int x = 0; x < w; x++)
				for (int c = 0; c < 4; c++) {
					int a = ((2 * y) * width + 2 * x) * 4 + c, b = ((2 * y + 1) * width + 2 * x) * 4 + c;
					out[(y * w + x) * 4 + c] = (rgba[a] + rgba[a + 4] + rgba[b] + rgba[b + 4]) / 4;
				}
		return new HdrImage(w, h, out);
	}
}
