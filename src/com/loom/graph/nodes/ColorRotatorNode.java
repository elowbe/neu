package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

public class ColorRotatorNode extends Node {
    {
        nodeDescription = "Cycles image color channels so output red=green, green=blue, and blue=red, preserving alpha.";
    }

	public ColorRotatorNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();

		if (inputImage == null) {
			getAttribute("outputImage").setValue(null);
			return;
		}

		int width = inputImage.getWidth();
		int height = inputImage.getHeight();

		BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				int rgb = inputImage.getRGB(x, y);
				
				int alpha = (rgb >> 24) & 0xff;
				int red = (rgb >> 16) & 0xff;
				int green = (rgb >> 8) & 0xff;
				int blue = rgb & 0xff;

				// Rotate colors: red -> green, green -> blue, blue -> red
				int newRgb = (alpha << 24) | (green << 16) | (blue << 8) | red;
				
				outputImage.setRGB(x, y, newRgb);
			}
		}

		getAttribute("outputImage").setValue(outputImage);
	}
}