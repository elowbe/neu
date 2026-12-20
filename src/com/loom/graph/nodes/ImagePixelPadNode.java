package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Pads an image with solid-color pixels (centered) until it reaches the target size.
 * The source pixels are copied 1:1; no resizing is performed. Dimensions already at or
 * above the target are left untouched.
 */
public class ImagePixelPadNode extends Node {
    {
        nodeDescription = "Centers an image on a solid-color canvas large enough to reach targetWidth/targetHeight without resizing or cropping source pixels. Dimensions already above target are retained; default padding color is white.";
    }


	public ImagePixelPadNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.INPUT, true));
		addAttribute(new Attribute(this, Color.class, "paddingColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Integer targetWidth = getAttributeValueAs("targetWidth", Integer.class);
		Integer targetHeight = getAttributeValueAs("targetHeight", Integer.class);
		Color paddingColor = getAttributeValueAs("paddingColor", Color.class);

		if (paddingColor == null) paddingColor = Color.WHITE;

		if (inputImage == null) {
			setError("Input image is required");
			return;
		}
		if (targetWidth == null || targetHeight == null || targetWidth <= 0 || targetHeight <= 0) {
			setError("targetWidth and targetHeight must be positive integers");
			return;
		}

		try {
			int srcW = inputImage.getWidth();
			int srcH = inputImage.getHeight();
			int outW = Math.max(srcW, targetWidth);
			int outH = Math.max(srcH, targetHeight);

			if (outW == srcW && outH == srcH) {
				setAttributeValue("outputImage", inputImage);
				setAttributeValue("error", null);
				return;
			}

			boolean alpha = inputImage.getColorModel().hasAlpha() || paddingColor.getAlpha() < 255;
			BufferedImage output = new BufferedImage(outW, outH,
					alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
			int offsetX = (outW - srcW) / 2;
			int offsetY = (outH - srcH) / 2;

			Graphics2D g2d = output.createGraphics();
			try {
				g2d.setComposite(java.awt.AlphaComposite.Src);
				g2d.setColor(paddingColor);
				g2d.fillRect(0, 0, outW, outH);
				g2d.drawImage(inputImage, offsetX, offsetY, null);
			} finally {
				g2d.dispose();
			}

			setAttributeValue("outputImage", output);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error padding image: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}
