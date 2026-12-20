package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageResizeWithPaddingNode extends Node {
    {
        nodeDescription = "Centers an image on a target-sized canvas, scaling down proportionally only when necessary and never upscaling; fills unused space with paddingColor.";
    }


	public ImageResizeWithPaddingNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "highQuality", IOState.INPUT, false, true));
		addAttribute(new Attribute(this, Color.class, "paddingColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Integer targetWidth = getAttributeValueAs("targetWidth", Integer.class);
		Integer targetHeight = getAttributeValueAs("targetHeight", Integer.class);
		Boolean highQuality = getAttributeValueAs("highQuality", Boolean.class);
		Color paddingColor = getAttributeValueAs("paddingColor", Color.class);

		if (highQuality == null) highQuality = true;
		if (paddingColor == null) paddingColor = Color.BLACK;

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

			// Compute scale to fit within target without upscaling
			double scaleW = (double) targetWidth / (double) srcW;
			double scaleH = (double) targetHeight / (double) srcH;
			double scale = Math.min(1.0, Math.min(scaleW, scaleH));

			int drawW = (int) Math.round(srcW * scale);
			int drawH = (int) Math.round(srcH * scale);

			// Center coordinates
			int offsetX = (targetWidth - drawW) / 2;
			int offsetY = (targetHeight - drawH) / 2;

			BufferedImage output = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
			Graphics2D g2d = output.createGraphics();
			try {
				// Fill with padding color
				g2d.setColor(paddingColor);
				g2d.fillRect(0, 0, targetWidth, targetHeight);

				if (highQuality) {
					g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
					g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
					g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				} else {
					g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
				}

				Image scaled = inputImage;
				if (scale < 1.0) {
					scaled = inputImage.getScaledInstance(drawW, drawH, Image.SCALE_SMOOTH);
				}
				g2d.drawImage(scaled, offsetX, offsetY, drawW, drawH, null);
			} finally {
				g2d.dispose();
			}

			setAttributeValue("outputImage", output);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error resizing image with padding: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}



