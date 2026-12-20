package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

/**
 * Scales an image by a factor using nearest-neighbor sampling, keeping hard
 * pixel edges (useful for pixel art).
 */
public class PixelImageScaleNode extends Node {
    {
        nodeDescription = "Scales both image dimensions by scaleFactor, rounds them to at least one pixel, and uses nearest-neighbor sampling to preserve pixel-art edges.";
    }


	public PixelImageScaleNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "scaleFactor", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
			Double scaleFactor = getAttributeValueAs("scaleFactor", Double.class);

			if (inputImage == null || scaleFactor == null) {
				setError("Input image or scale factor is null");
				return;
			}

			if (scaleFactor <= 0) {
				setError("Scale factor must be greater than 0");
				return;
			}

			int targetWidth = Math.max(1, (int) Math.round(inputImage.getWidth() * scaleFactor));
			int targetHeight = Math.max(1, (int) Math.round(inputImage.getHeight() * scaleFactor));

			getAttribute("outputImage").setValue(PixelImageResizeNode.nearestNeighbor(inputImage, targetWidth, targetHeight));
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			e.printStackTrace();
			setError("Error scaling image: " + e.getMessage());
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputImage").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
