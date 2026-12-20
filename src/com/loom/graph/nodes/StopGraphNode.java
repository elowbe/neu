package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StopGraphNode extends Node {
    {
        nodeDescription = "Stops this node's owning graph and sets stopped=true on success; the reason input is currently unused.";
    }


	public StopGraphNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "reason", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "stopped", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			getGraph().stop();
			getAttribute("stopped").setValue(true);
		} catch (Exception e) {
			getAttribute("stopped").setValue(false);
			getAttribute("error").setValue("Failed to stop graph: " + e.getMessage());
		}
	}
}


