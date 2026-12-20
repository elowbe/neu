package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;

public class BlurNode extends Node {
    {
        nodeDescription = "Applies a uniform square box blur with kernel width 2*radius+1; leaves border pixels unchanged and requires a positive integer radius.";
    }

	public BlurNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "radius", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
		Integer radius = (Integer) getAttribute("radius").getValue();

		if (inputImage == null || radius == null || radius < 1) {
			getAttribute("outputImage").setValue(null);
			return;
		}

		int size = radius * 2 + 1;
		float weight = 1.0f / (size * size);
		float[] data = new float[size * size];
		for (int i = 0; i < data.length; i++) {
			data[i] = weight;
		}

		Kernel kernel = new Kernel(size, size, data);
		ConvolveOp op = new ConvolveOp(kernel, ConvolveOp.EDGE_NO_OP, null);
		BufferedImage outputImage = op.filter(inputImage, null);

		getAttribute("outputImage").setValue(outputImage);
	}
}


