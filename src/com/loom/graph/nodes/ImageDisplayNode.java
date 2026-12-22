package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.ImageDisplayFrame;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageDisplayNode extends Node {
    {
        nodeDescription = "Opens the supplied BufferedImage in the image viewer.";
    }

	public ImageDisplayNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, true));

	}

	public void execute() {
		try {
			Object val = getAttribute("image").getValue();
			if (val instanceof BufferedImage) {
				BufferedImage input = (BufferedImage) val;
				ImageDisplayFrame.showImage(input);
			}
			
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}