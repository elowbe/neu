package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SoftSyncNode extends Node {
    {
        nodeDescription = "Runs when either connected input has a value and required synchronization dependencies are ready, preferring input1's value over input2; does not wait for both optional inputs.";
    }

	// A node used for syncing. Ex. When you have two buttons that need to activate similar nodes
	public SoftSyncNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "input1", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "input2", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
	}

	public boolean isReady() {

		for (int i = 0; i < getAttributes().size(); i++) {
			Attribute attr = getAttributes().get(i);
			if (attr.isOutput())
				continue;
			if (attr.label.equals("sync") && attr.getConnected() != null && attr.getValue() == null)
				return false;
			if (attr.getValue() == null
					&& (attr.required || (attr.label.equals("sync") && attr.getConnected() != null))) {
				return false;
			}
		}
		if (getAttribute("input1").getConnected() != null && getAttribute("input1").getValue() != null) {
			return true;
		}
		if (getAttribute("input2").getConnected() != null && getAttribute("input2").getValue() != null) {
			return true;
		}
		return false;
	}

	@Override
	public void execute() {
		Object input1 = getAttribute("input1").getValue();
		Object input2 = getAttribute("input2").getValue();

		if (input1 != null) {
			getAttribute("output").setValue(input1);
		} else {
			getAttribute("output").setValue(input2);

		}
	}
}