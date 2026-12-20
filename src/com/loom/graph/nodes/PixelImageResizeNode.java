package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

/**
 * Resizes an image to an exact width and height using nearest-neighbor sampling,
 * keeping hard pixel edges (useful for pixel art).
 */
public class PixelImageResizeNode extends Node {
    {
        nodeDescription = "Resizes an image to exact width/height using nearest-neighbor pixel-center sampling, preserving hard pixel edges and alpha without smoothing.";
    }


	public PixelImageResizeNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
			Integer width = getAttributeValueAs("width", Integer.class);
			Integer height = getAttributeValueAs("height", Integer.class);

			if (inputImage == null || width == null || height == null) {
				setError("Input image, width, or height is null");
				return;
			}

			if (width <= 0 || height <= 0) {
				setError("Width and height must be positive");
				return;
			}

			getAttribute("outputImage").setValue(nearestNeighbor(inputImage, width, height));
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			e.printStackTrace();
			setError("Error resizing image: " + e.getMessage());
		}
	}

	static BufferedImage nearestNeighbor(BufferedImage inputImage, int targetWidth, int targetHeight) {
		int sourceWidth = inputImage.getWidth();
		int sourceHeight = inputImage.getHeight();

		int[] sourcePixels = inputImage.getRGB(0, 0, sourceWidth, sourceHeight, null, 0, sourceWidth);
		int[] targetPixels = new int[targetWidth * targetHeight];

		int[] sourceXs = new int[targetWidth];
		for (int x = 0; x < targetWidth; x++) {
			sourceXs[x] = Math.min(sourceWidth - 1, (int) ((x + 0.5) * sourceWidth / targetWidth));
		}

		for (int y = 0; y < targetHeight; y++) {
			int sourceY = Math.min(sourceHeight - 1, (int) ((y + 0.5) * sourceHeight / targetHeight));
			int sourceRow = sourceY * sourceWidth;
			int targetRow = y * targetWidth;
			for (int x = 0; x < targetWidth; x++) {
				targetPixels[targetRow + x] = sourcePixels[sourceRow + sourceXs[x]];
			}
		}

		BufferedImage outputImage = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
		outputImage.setRGB(0, 0, targetWidth, targetHeight, targetPixels, 0, targetWidth);
		return outputImage;
	}

	private void setError(String errorMessage) {
		getAttribute("outputImage").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
