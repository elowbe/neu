package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
public class UiGetValue extends Node {
    {
        nodeDescription = "Reads the current value from a Display implementing ValuableDisplay and publishes it once.";
    }


	public UiGetValue(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "value", IOState.OUTPUT, false));
		category = "UI";
	}

	public void execute() {
		Display display = getAttribute("ui").getValue() instanceof Display ? (Display) getAttribute("ui").getValue()
				: null;
		if (display instanceof ValuableDisplay) {
			getAttribute("value").setValue(((ValuableDisplay) display).getValue());
		}
	}
}
