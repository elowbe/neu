package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiDestroyNode extends Node {
    {
        nodeDescription = "Destroys the supplied live UI Display.";
    }


	public UiDestroyNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
	}

	public void execute() {
		Display display = getAttribute("ui").getValue() instanceof Display
				? (Display) getAttribute("ui").getValue()
				: null;
		if (display != null) {
			display.destroy();
		}
	}
}
