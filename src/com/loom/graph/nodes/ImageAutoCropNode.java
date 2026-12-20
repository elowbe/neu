package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Crops away the border of solid background color around an image. Pixels within
 * {@code tolerance} (per channel, 0-255) of the background color count as background,
 * as do fully transparent pixels (whatever their RGB data). If the background color itself
 * is transparent (alpha 0), pixels match on alpha alone and RGB is ignored; otherwise alpha
 * must also be within tolerance.
 */
public class ImageAutoCropNode extends Node {
    {
        nodeDescription = "Crops away background-colored and fully transparent borders, comparing each RGB channel against backgroundColor within tolerance. Defaults to white background; errors if the image contains only background.";
    }


	public ImageAutoCropNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Color.class, "backgroundColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "tolerance", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Color backgroundColor = getAttributeValueAs("backgroundColor", Color.class);
		Integer tolerance = getAttributeValueAs("tolerance", Integer.class);

		if (backgroundColor == null) backgroundColor = Color.WHITE;
		if (tolerance == null || tolerance < 0) tolerance = 0;

		if (inputImage == null) {
			setError("Input image is required");
			return;
		}

		try {
			int w = inputImage.getWidth();
			int h = inputImage.getHeight();
			int minX = w, minY = h, maxX = -1, maxY = -1;

			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					if (!isBackground(inputImage.getRGB(x, y), backgroundColor, tolerance)) {
						if (x < minX) minX = x;
						if (x > maxX) maxX = x;
						if (y < minY) minY = y;
						if (y > maxY) maxY = y;
					}
				}
			}

			if (maxX < 0) {
				setError("Image contains only the background color");
				return;
			}

			int cropW = maxX - minX + 1;
			int cropH = maxY - minY + 1;
			if (cropW == w && cropH == h) {
				setAttributeValue("outputImage", inputImage);
			} else {
				BufferedImage output = new BufferedImage(cropW, cropH,
						inputImage.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
				int[] pixels = inputImage.getRGB(minX, minY, cropW, cropH, null, 0, cropW);
				output.setRGB(0, 0, cropW, cropH, pixels, 0, cropW);
				setAttributeValue("outputImage", output);
			}
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error auto-cropping image: " + e.getMessage());
		}
	}

	private static boolean isBackground(int argb, Color bg, int tolerance) {
		int alpha = argb >>> 24;
		// Fully transparent pixels are background regardless of their stored RGB data.
		if (alpha == 0) return true;
		// A transparent background color matches on alpha alone; its RGB is meaningless.
		if (bg.getAlpha() == 0) return alpha <= tolerance;
		if (Math.abs(alpha - bg.getAlpha()) > tolerance) return false;
		return Math.abs(((argb >> 16) & 0xFF) - bg.getRed()) <= tolerance
				&& Math.abs(((argb >> 8) & 0xFF) - bg.getGreen()) <= tolerance
				&& Math.abs((argb & 0xFF) - bg.getBlue()) <= tolerance;
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}
