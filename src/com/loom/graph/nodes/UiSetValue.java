package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiSetValue extends Node {
    {
        nodeDescription = "Sets new-value on a live Display implementing ValuableDisplay, allowing graph nodes to update UI content or selection.";
    }


	public UiSetValue(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "new-value", IOState.INPUT, true));
		category = "UI";
	}

	public void execute() {
		Display display = getAttribute("ui").getValue() instanceof Display ? (Display) getAttribute("ui").getValue()
				: null;
		if (display instanceof ValuableDisplay) {
			ValuableDisplay disp = (ValuableDisplay) display;
			disp.setValue(getAttribute("new-value").getValue());
		}else {
		}
	}
}
