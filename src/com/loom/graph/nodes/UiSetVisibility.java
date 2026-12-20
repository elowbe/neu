
package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiSetVisibility extends Node {
    {
        nodeDescription = "Sets a Display's visible state and the inverse hidden flag from is-visible.";
    }


	public UiSetVisibility(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "is-visible", IOState.INPUT, true));

	}

	public void execute() {
		Display display = getAttribute("ui").getValue() instanceof Display
				? (Display) getAttribute("ui").getValue()
				: null;
		boolean visible = getAttributeValueAs("is-visible", Boolean.class);
		if (display != null) {
			display.setVisible(visible);
			display.hidden  = !visible;
		}
	}
}
