package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

public class ImageRemoveTransparencyNode extends Node {
    {
        nodeDescription = "Composites an image over backgroundColor, defaulting to white, and returns an opaque RGB image.";
    }

	public ImageRemoveTransparencyNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Color.class, "backgroundColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
		Color backgroundColor = (Color) getAttribute("backgroundColor").getValue();

		if (inputImage == null) {
			setError("Input image is null");
			return;
		}

		if (backgroundColor == null) {
			backgroundColor = Color.WHITE;
		}

		try {
			int width = inputImage.getWidth();
			int height = inputImage.getHeight();

			// Create an opaque RGB image (no alpha)
			BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
			Graphics2D g2d = outputImage.createGraphics();

			// High quality rendering hints
			g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

			// Paint background
			g2d.setColor(backgroundColor);
			g2d.fillRect(0, 0, width, height);

			// Draw the source image on top (alpha will be composited over background)
			g2d.drawImage(inputImage, 0, 0, null);
			g2d.dispose();

			getAttribute("outputImage").setValue(outputImage);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error removing transparency: " + e.getMessage());
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputImage").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}


