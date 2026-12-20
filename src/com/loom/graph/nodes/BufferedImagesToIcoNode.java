package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Node that saves one or more images as a multi-resolution Windows .ico file.
 *
 * Inputs:
 * - images (required):
 *   Accepts any of the following:
 *     - BufferedImage
 *     - java.awt.Image
 *     - String file path to an image (png/jpg/ico)
 *     - List/array of any mix of the above
 *     - String containing multiple paths separated by commas/semicolons/newlines
 * - outputPath (optional):
 *     Where to write the .ico. If a directory is given, the file will be named icon.ico inside it.
 *     If empty, defaults to ./icon.ico. Ensures parent directories exist. Appends .ico if missing.
 * - sizes (optional):
 *     Comma/space-separated integers, e.g. "16,32,48,256". When a single input image is provided,
 *     the image is resized to each size and all variants are embedded in the .ico.
 *     When multiple input images are provided, they are embedded as-is; sizes are ignored.
 * - overwrite (optional, boolean):
 *     If false and target exists, a unique filename with numeric suffix is generated.
 *
 * Outputs:
 * - icoPath: Absolute path to the written .ico file
 * - status: Status string
 */
public class BufferedImagesToIcoNode extends Node {
    {
        nodeDescription = "Writes an ICO file from one image or multiple supplied images. A single image is resized to the requested sizes; multiple images retain their sizes. Supports overwrite or a unique output filename.";
    }


	public BufferedImagesToIcoNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, Object.class, "images", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "sizes", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "overwrite", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "icoPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object imagesVal = getAttribute("images").getValue();
			if (imagesVal == null) {
			
				return;
			}

			List<BufferedImage> inputImages = collectImages(imagesVal);
			if (inputImages.isEmpty()) {
			
				return;
			}

			String sizesStr = str(getAttribute("sizes").getValue());
			int[] sizes = parseSizesOrDefault(sizesStr);

			String outputPathStr = str(getAttribute("outputPath").getValue());
			Path outPath = resolveOutputPath(outputPathStr);
			boolean overwrite = parseBoolean(getAttribute("overwrite").getValue(), true);
			if (!overwrite && Files.exists(outPath)) {
				outPath = uniquify(outPath);
			}

			Files.createDirectories(outPath.getParent());

			List<BufferedImage> toWrite = new ArrayList<>();
			if (inputImages.size() == 1) {
				BufferedImage base = ensureArgb(inputImages.get(0));
				for (int s : sizes) {
					toWrite.add(resize(base, s, s));
				}
			} else {
				for (BufferedImage img : inputImages) {
					toWrite.add(ensureArgb(img));
				}
			}

			getAttribute("status").setValue("Writing .ico with " + toWrite.size() + " image(s)...");
			try (java.io.OutputStream os = Files.newOutputStream(outPath)) {
				writeIcoToStream(toWrite, os);
			}

			getAttribute("icoPath").setValue(outPath.toAbsolutePath().toString());
			getAttribute("status").setValue("\u2713 ICO written: " + outPath.getFileName());
		} catch (Exception e) {
			getAttribute("icoPath").setValue("");
			getAttribute("status").setValue("\u274c " + safeMsg(e));
			e.printStackTrace();
		}
	}

	private static List<BufferedImage> collectImages(Object val) throws IOException {
		List<BufferedImage> out = new ArrayList<>();
		if (val == null) return out;

		if (val instanceof BufferedImage) {
			out.add((BufferedImage) val);
			return out;
		}
		if (val instanceof Image) {
			out.add(convertToBufferedImage((Image) val));
			return out;
		}
		if (val instanceof CharSequence) {
			String s = val.toString().replace("\"", "").replace("'", "").trim();
			if (!s.isEmpty()) {
				// Split by common separators for multiple paths
				String[] parts = s.split("[\\r\\n,;|]+");
				for (String p : parts) {
					String path = p.trim();
					if (path.isEmpty()) continue;
					File f = new File(path);
					if (f.exists() && f.isFile()) {
						BufferedImage img = ImageIO.read(f);
						if (img != null) out.add(img);
					}
				}
			}
			return out;
		}
		if (val.getClass().isArray()) {
			int len = java.lang.reflect.Array.getLength(val);
			for (int i = 0; i < len; i++) {
				Object item = java.lang.reflect.Array.get(val, i);
				out.addAll(collectImages(item));
			}
			return out;
		}
		if (val instanceof Iterable<?>) {
			for (Object item : (Iterable<?>) val) {
				out.addAll(collectImages(item));
			}
			return out;
		}
		return out;
	}

	private static Path resolveOutputPath(String outputPathStr) {
		Path out;
		if (outputPathStr == null || outputPathStr.trim().isEmpty()) {
			out = Paths.get("./icon.ico");
		} else {
			Path p = Paths.get(outputPathStr);
			if (Files.isDirectory(p)) {
				out = p.resolve("icon.ico");
			} else {
				String name = p.getFileName() != null ? p.getFileName().toString() : "icon.ico";
				if (!name.toLowerCase().endsWith(".ico")) {
					p = p.resolveSibling(name + ".ico");
				}
				out = p;
			}
		}
		return out;
	}

	private static Path uniquify(Path desired) {
		if (!Files.exists(desired)) return desired;
		String base = desired.getFileName().toString();
		String name = base;
		String prefix;
		if (name.toLowerCase().endsWith(".ico")) {
			prefix = name.substring(0, name.length() - 4);
		} else {
			prefix = name;
		}
		Path dir = desired.getParent() != null ? desired.getParent() : Paths.get(".");
		int i = 1;
		while (true) {
			Path cand = dir.resolve(prefix + " (" + i + ").ico");
			if (!Files.exists(cand)) return cand;
			i++;
		}
	}

	private static int[] parseSizesOrDefault(String s) {
		if (s == null || s.trim().isEmpty()) return new int[]{16, 32, 48, 256};
		List<Integer> vals = new ArrayList<>();
		String[] parts = s.split("[\\s,;|]+");
		for (String p : parts) {
			try {
				int v = Integer.parseInt(p.trim());
				if (v > 0) vals.add(v);
			} catch (NumberFormatException ignored) {}
		}
		if (vals.isEmpty()) return new int[]{16, 32, 48, 256};
		int[] a = new int[vals.size()];
		for (int i = 0; i < vals.size(); i++) a[i] = vals.get(i);
		return a;
	}

	private static boolean parseBoolean(Object v, boolean def) {
		if (v == null) return def;
		if (v instanceof Boolean) return (Boolean) v;
		String s = v.toString().trim().toLowerCase();
		if (s.isEmpty()) return def;
		return Arrays.asList("true", "1", "yes", "y", "on").contains(s);
	}

	private static String str(Object v) {
		return v == null ? "" : v.toString().trim();
	}

	private static String safeMsg(Throwable t) {
		String m = t.getMessage();
		return m != null && !m.isEmpty() ? m : t.getClass().getSimpleName();
	}

	private static BufferedImage ensureArgb(BufferedImage src) {
		if (src.getType() == BufferedImage.TYPE_INT_ARGB) return src;
		BufferedImage img = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.drawImage(src, 0, 0, null);
		g.dispose();
		return img;
	}

	private static BufferedImage convertToBufferedImage(Image image) {
		if (image instanceof BufferedImage) return (BufferedImage) image;
		int w = image.getWidth(null);
		int h = image.getHeight(null);
		if (w <= 0) w = 256;
		if (h <= 0) h = 256;
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2d = out.createGraphics();
		g2d.drawImage(image, 0, 0, null);
		g2d.dispose();
		return out;
	}

	private static BufferedImage resize(BufferedImage src, int w, int h) {
		if (src.getWidth() == w && src.getHeight() == h) return src;
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
		g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
		Image scaled = src.getScaledInstance(w, h, Image.SCALE_SMOOTH);
		g.drawImage(scaled, 0, 0, null);
		g.dispose();
		return out;
	}

	// ICO writer (matches the format produced in ChangeAppIconNode)
	private static void writeIcoToStream(List<BufferedImage> images, java.io.OutputStream os) throws IOException {
		writeShort(os, 0);      // reserved
		writeShort(os, 1);      // type = 1 (icon)
		writeShort(os, images.size());

		List<byte[]> blobs = new ArrayList<>();
		List<Boolean> isPng = new ArrayList<>();
		for (BufferedImage bi : images) {
			if (bi.getWidth() >= 256 || bi.getHeight() >= 256) {
				blobs.add(encodePng(bi));
				isPng.add(Boolean.TRUE);
			} else {
				blobs.add(encodeBmp(bi));
				isPng.add(Boolean.FALSE);
			}
		}

		int offset = 6 + (16 * images.size());
		for (int i = 0; i < images.size(); i++) {
			BufferedImage img = images.get(i);
			byte[] data = blobs.get(i);
			int w = img.getWidth();
			int h = img.getHeight();
			os.write(w >= 256 ? 0 : w);
			os.write(h >= 256 ? 0 : h);
			os.write(0); // palette
			os.write(0); // reserved
			writeShort(os, 1);     // color planes
			writeShort(os, 32);    // bits per pixel
			writeInt(os, data.length);
			writeInt(os, offset);
			offset += data.length;
		}

		for (byte[] b : blobs) os.write(b);
	}

	private static byte[] encodeBmp(BufferedImage src) throws IOException {
		int w = src.getWidth();
		int h = src.getHeight();
		BufferedImage img = ensureArgb(src);
		int andStride = ((w + 31) / 32) * 4;
		int xorSize = w * 4 * h;
		int andSize = andStride * h;

		java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
		writeInt(baos, 40);        // BITMAPINFOHEADER size
		writeInt(baos, w);
		writeInt(baos, h * 2);     // XOR + AND mask height
		writeShort(baos, 1);       // planes
		writeShort(baos, 32);      // bpp
		writeInt(baos, 0);         // compression (BI_RGB)
		writeInt(baos, xorSize + andSize);

		writeInt(baos, 0); // XPelsPerMeter
		writeInt(baos, 0); // YPelsPerMeter
		writeInt(baos, 0); // clrUsed
		writeInt(baos, 0); // clrImportant

		for (int y = h - 1; y >= 0; y--) {
			for (int x = 0; x < w; x++) {
				int argb = img.getRGB(x, y);
				int a = (argb >>> 24) & 0xFF;
				int r = (argb >>> 16) & 0xFF;
				int g = (argb >>> 8) & 0xFF;
				int b = (argb) & 0xFF;
				baos.write(b);
				baos.write(g);
				baos.write(r);
				baos.write(a);
			}
		}

		for (int y = h - 1; y >= 0; y--) {
			int bitPos = 7, cur = 0, written = 0;
			for (int x = 0; x < w; x++) {
				int a = (img.getRGB(x, y) >>> 24) & 0xFF;
				boolean transparent = a < 128;
				if (transparent) cur |= (1 << bitPos);
				bitPos--;
				if (bitPos < 0) { baos.write(cur); written++; bitPos = 7; cur = 0; }
			}
			if (bitPos != 7) { baos.write(cur); written++; }
			while (written < andStride) { baos.write(0); written++; }
		}
		return baos.toByteArray();
	}

	private static byte[] encodePng(BufferedImage src) throws IOException {
		java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
		BufferedImage img = ensureArgb(src);
		ImageIO.write(img, "png", baos);
		return baos.toByteArray();
	}

	private static void writeShort(java.io.OutputStream os, int v) throws IOException {
		os.write(v & 0xFF);
		os.write((v >> 8) & 0xFF);
	}

	private static void writeInt(java.io.OutputStream os, int v) throws IOException {
		os.write(v & 0xFF);
		os.write((v >> 8) & 0xFF);
		os.write((v >> 16) & 0xFF);
		os.write((v >> 24) & 0xFF);
	}
}


