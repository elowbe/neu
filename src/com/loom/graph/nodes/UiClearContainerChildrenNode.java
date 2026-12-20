package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.jinteractive.gui.ContainerDisplay;
import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiClearContainerChildrenNode extends Node {
    {
        nodeDescription = "Removes the child displays from the supplied ContainerDisplay by calling clearChildren.";
    }


	public UiClearContainerChildrenNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, ContainerDisplay.class, "container", IOState.INPUT, true));
	}

	public void execute() {
		ContainerDisplay display = getAttribute("container").getValue() instanceof ContainerDisplay
				? (ContainerDisplay) getAttribute("container").getValue()
				: null;
		if (display != null) {
			display.clearChildren();
		}
	}
}
