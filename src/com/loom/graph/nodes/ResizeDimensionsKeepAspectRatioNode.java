package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ResizeDimensionsKeepAspectRatioNode extends Node {
    {
        nodeDescription = "Calculates proportional dimensions fitting inside targetWidth/targetHeight from an input width/height pair; returns dimensions only, without processing an image.";
    }

	public ResizeDimensionsKeepAspectRatioNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "inputWidth", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "inputHeight", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "adjustedWidth", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "adjustedHeight", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Integer inputWidth = getAttributeValueAs("inputWidth", Integer.class);
		Integer inputHeight = getAttributeValueAs("inputHeight", Integer.class);
		Integer targetWidth = getAttributeValueAs("targetWidth", Integer.class);
		Integer targetHeight = getAttributeValueAs("targetHeight", Integer.class);

		if (inputWidth == null || inputHeight == null || targetWidth == null || targetHeight == null) {
			getAttribute("adjustedWidth").setValue(null);
			getAttribute("adjustedHeight").setValue(null);
			getAttribute("error").setValue("Missing input parameters");
			return;
		}

		try {
			if (inputWidth <= 0 || inputHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
				getAttribute("adjustedWidth").setValue(null);
				getAttribute("adjustedHeight").setValue(null);
				getAttribute("error").setValue("Dimensions must be positive");
				return;
			}

			double widthScale = (double) targetWidth / (double) inputWidth;
			double heightScale = (double) targetHeight / (double) inputHeight;
			double scale = Math.min(widthScale, heightScale);

			int newWidth = (int) Math.round(inputWidth * scale);
			int newHeight = (int) Math.round(inputHeight * scale);

			getAttribute("adjustedWidth").setValue(newWidth);
			getAttribute("adjustedHeight").setValue(newHeight);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("adjustedWidth").setValue(null);
			getAttribute("adjustedHeight").setValue(null);
			getAttribute("error").setValue("Error resizing dimensions: " + e.getMessage());
		}
	}
}































