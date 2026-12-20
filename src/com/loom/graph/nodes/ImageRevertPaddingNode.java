package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Reverts an image that was resized with ImageResizeWithPaddingNode.
 * Given:
 * - keyImage: The original image before padding was applied (used to determine original dimensions)
 * - inputImage: An image with the same aspect ratio as the padded output (may be at a different resolution)
 * 
 * This node extracts the content region (removes padding) and scales it back to match the keyImage dimensions.
 */
public class ImageRevertPaddingNode extends Node {
    {
        nodeDescription = "Uses keyImage's dimensions to infer and crop centered padding from inputImage, then resizes the remaining content back to the key image's dimensions.";
    }


	public ImageRevertPaddingNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "keyImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "highQuality", IOState.INPUT, false, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage keyImage = getAttributeValueAs("keyImage", BufferedImage.class);
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Boolean highQuality = getAttributeValueAs("highQuality", Boolean.class);

		if (highQuality == null) highQuality = true;

		if (keyImage == null) {
			setError("Key image is required");
			return;
		}
		if (inputImage == null) {
			setError("Input image is required");
			return;
		}

		try {
			// Original dimensions (what we want to restore to)
			int originalW = keyImage.getWidth();
			int originalH = keyImage.getHeight();

			// Input (padded) image dimensions
			int inputW = inputImage.getWidth();
			int inputH = inputImage.getHeight();

			// Replicate the padding calculation from ImageResizeWithPaddingNode
			// to determine where the content region is within the input image.
			// 
			// The original padding node used:
			// - scale = min(1.0, min(targetWidth/srcW, targetHeight/srcH))
			// - drawW = srcW * scale, drawH = srcH * scale
			// - offsetX = (targetWidth - drawW) / 2, offsetY = (targetHeight - drawH) / 2
			//
			// Here, we know originalW/originalH (the srcW/srcH) and we know
			// inputW/inputH represents a canvas with the same aspect ratio as 
			// the original padded output. We need to calculate the content region.

			// Calculate what the scale factor would have been
			double scaleW = (double) inputW / (double) originalW;
			double scaleH = (double) inputH / (double) originalH;
			double scale = Math.min(1.0, Math.min(scaleW, scaleH));

			// Calculate the dimensions of the content region in the input image
			int contentW = (int) Math.round(originalW * scale);
			int contentH = (int) Math.round(originalH * scale);

			// Calculate the offset (where the content region starts)
			int offsetX = (inputW - contentW) / 2;
			int offsetY = (inputH - contentH) / 2;

			// Ensure we don't go out of bounds
			if (offsetX < 0) offsetX = 0;
			if (offsetY < 0) offsetY = 0;
			if (offsetX + contentW > inputW) contentW = inputW - offsetX;
			if (offsetY + contentH > inputH) contentH = inputH - offsetY;

			// Extract the content region from the input image
			BufferedImage cropped = inputImage.getSubimage(offsetX, offsetY, contentW, contentH);

			// Create output image at original dimensions
			BufferedImage output = new BufferedImage(originalW, originalH, BufferedImage.TYPE_INT_RGB);
			Graphics2D g2d = output.createGraphics();
			try {
				if (highQuality) {
					g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
					g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
					g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				} else {
					g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
				}

				// Scale the cropped content back to original dimensions
				g2d.drawImage(cropped, 0, 0, originalW, originalH, null);
			} finally {
				g2d.dispose();
			}

			setAttributeValue("outputImage", output);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error reverting padded image: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}
