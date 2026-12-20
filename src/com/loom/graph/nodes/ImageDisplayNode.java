package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import javax.swing.JFrame;

import com.loom.ImageDisplayFrame;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageDisplayNode extends Node {
    {
        nodeDescription = "Opens the supplied BufferedImage in a separate ImageDisplayFrame window.";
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
				new ImageDisplayFrame(input).setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
			}
			
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}