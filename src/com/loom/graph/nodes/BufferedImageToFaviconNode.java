package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class BufferedImageToFaviconNode extends Node {
    {
        nodeDescription = "Resizes one image into the requested square icon sizes and returns a PNG-backed ICO/favicon byte array; defaults to 16, 32, and 48 pixels.";
    }


	public BufferedImageToFaviconNode(Graph graph) {
		super(graph);

		// Inputs
		addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "sizes", IOState.INPUT, true)); // comma-separated sizes
		setAttribute("sizes", "16,32,48");

		// Outputs
		addAttribute(new Attribute(this, Object.class, "favicon", IOState.OUTPUT, false)); // byte[] ICO data
	}

	@Override
	public void execute() {
		Object imageObj = getAttribute("image").getValue();
		if (!(imageObj instanceof BufferedImage)) {
			getAttribute("error").setValue("Invalid input: image must be BufferedImage");
			return;
		}
		BufferedImage source = (BufferedImage) imageObj;

		String sizesStr = "16,32,48";
		if (getAttribute("sizes").getValue() instanceof String) {
			sizesStr = (String) getAttribute("sizes").getValue();
		}
		int[] sizes = parseSizes(sizesStr);
		if (sizes.length == 0) {
			sizes = new int[]{16, 32, 48};
		}

		List<BufferedImage> variants = new ArrayList<>();
		for (int size : sizes) {
			variants.add(resizeToSquare(source, size));
		}

		try {
			byte[] ico = encodePngBasedIco(variants);
			getAttribute("favicon").setValue(ico);
		} catch (IOException e) {
			getAttribute("error").setValue("Failed to encode ICO: " + e.getMessage());
		}
	}

	private int[] parseSizes(String sizesStr) {
		try {
			return Arrays.stream(sizesStr.split(","))
					.map(String::trim)
					.filter(s -> !s.isEmpty())
					.mapToInt(Integer::parseInt)
					.filter(s -> s > 0)
					.distinct()
					.sorted()
					.toArray();
		} catch (Exception e) {
			return new int[0];
		}
	}

	private BufferedImage resizeToSquare(BufferedImage src, int size) {
		BufferedImage dst = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2d = dst.createGraphics();
		try {
			g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g2d.drawImage(src, 0, 0, size, size, null);
		} finally {
			g2d.dispose();
		}
		return dst;
	}

	private byte[] encodePngBasedIco(List<BufferedImage> images) throws IOException {
		// Prepare PNG bytes for each image
		ArrayList<byte[]> pngImages = new ArrayList<>(images.size());
		for (BufferedImage img : images) {
			ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
			ImageIO.write(img, "png", pngOut);
			pngImages.add(pngOut.toByteArray());
		}

		int count = pngImages.size();
		int headerSize = 6;
		int dirEntrySize = 16;
		int directorySize = count * dirEntrySize;
		int imageDataOffsetBase = headerSize + directorySize;

		ByteArrayOutputStream out = new ByteArrayOutputStream();

		// ICONDIR
		writeLEShort(out, 0); // reserved
		writeLEShort(out, 1); // type = 1 (icon)
		writeLEShort(out, count); // count

		// Prepare offsets
		int runningOffset = imageDataOffsetBase;
		for (int i = 0; i < count; i++) {
			BufferedImage img = images.get(i);
			byte[] png = pngImages.get(i);
			int width = img.getWidth();
			int height = img.getHeight();

			out.write(width >= 256 ? 0 : width); // bWidth (0 means 256)
			out.write(height >= 256 ? 0 : height); // bHeight (0 means 256)
			out.write(0); // bColorCount
			out.write(0); // bReserved
			writeLEShort(out, 0); // wPlanes (0 for PNG data)
			writeLEShort(out, 0); // wBitCount (0 for PNG data)
			writeLEInt(out, png.length); // dwBytesInRes
			writeLEInt(out, runningOffset); // dwImageOffset

			runningOffset += png.length;
		}

		// Image data blocks
		for (byte[] png : pngImages) {
			out.write(png);
		}

		return out.toByteArray();
	}

	private void writeLEShort(ByteArrayOutputStream out, int value) throws IOException {
		out.write(value & 0xFF);
		out.write((value >> 8) & 0xFF);
	}

	private void writeLEInt(ByteArrayOutputStream out, int value) throws IOException {
		out.write(value & 0xFF);
		out.write((value >> 8) & 0xFF);
		out.write((value >> 16) & 0xFF);
		out.write((value >> 24) & 0xFF);
	}
}


