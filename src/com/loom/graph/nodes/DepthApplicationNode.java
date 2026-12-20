package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DepthApplicationNode extends Node {
    {
        nodeDescription = "Combines a color image and depth map using horizontal and vertical tilt values through DepthApplicationSupport, producing a depth-shifted image.";
    }

	public DepthApplicationNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "tilt-x", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "tilt-y", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "output-image", IOState.OUTPUT, false));
	}

	DepthApplicationVulkan renderer() {
		return null;
	}

	@Override
	public void execute() {
		try {
			BufferedImage colorImage = (BufferedImage) getAttribute("color-image").getValue();
			BufferedImage depthImage = (BufferedImage) getAttribute("depth-image").getValue();
			double tiltX = ((Number) getAttribute("tilt-x").getValue()).doubleValue();
			double tiltY = ((Number) getAttribute("tilt-y").getValue()).doubleValue();
			setAttribute("output-image", DepthApplicationSupport.apply(colorImage, depthImage, tiltX, tiltY, renderer()));
			setAttribute("error", null);
		} catch (Exception e) {
			setAttribute("output-image", null);
			setAttribute("error", "Error processing image: " + e.getMessage());
		}
	}
}
