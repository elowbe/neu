package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiSetEnabled extends Node {
    {
        nodeDescription = "Sets a live Display's enabled state from is-enabled, allowing or disabling interaction.";
    }


	public UiSetEnabled(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "is-enabled", IOState.INPUT, true));

	}

	public void execute() {
		Display display = getAttribute("ui").getValue() instanceof Display
				? (Display) getAttribute("ui").getValue()
				: null;
		boolean enabled = getAttributeValueAs("is-enabled", Boolean.class);
		if (display != null) {
			display.setEnabled(enabled);
		}
	}
}