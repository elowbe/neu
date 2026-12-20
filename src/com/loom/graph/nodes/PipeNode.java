package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class PipeNode extends Node {
    {
        nodeDescription = "Passes a connected input value to output after required inputs and synchronization dependencies are ready; does not run without an upstream input connection.";
    }

	// A node that doesnt wait for the input but passes it through if it is there.
	public PipeNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, false));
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
		if (getAttribute("input").getConnected() != null) {
			return true;
		}
	
		return false;
	}

	@Override
	public void execute() {
		Object input = getAttribute("input").getValue();

		if (input != null) {
			getAttribute("output").setValue(input);
		}
	}
}