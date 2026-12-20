package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiResetValueNode extends Node {
    {
        nodeDescription = "Resets a ValuableDisplay's value by passing null to setValue; has no effect on displays without that interface.";
    }


	public UiResetValueNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
		category = "UI";
	}

	public void execute() {
		Display display = getAttribute("ui").getValue() instanceof Display ? (Display) getAttribute("ui").getValue()
				: null;
		if (display instanceof ValuableDisplay) {
			
			ValuableDisplay valuableDisplay = (ValuableDisplay) display;
			valuableDisplay.setValue(null);
		} else {
		}
	}
}





















