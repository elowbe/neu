package com.loom.graph.nodes;

import com.jinteractive.gui.ContainerDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiAddChild extends Node {
    {
        nodeDescription = "Adds a Display as a child of a ContainerDisplay, modifying the live UI hierarchy.";
    }


	public UiAddChild(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, ContainerDisplay.class, "parent", IOState.INPUT, true));
		addAttribute(new Attribute(this, Display.class, "new-child", IOState.INPUT, true));
		category = "UI";
	}

	public void execute() {
		ContainerDisplay display = getAttributeValueAs("parent", ContainerDisplay.class);
		Display child = getAttributeValueAs("new-child", Display.class);
		if (display != null && child != null) {
			display.add(child);
		}
	}
}
