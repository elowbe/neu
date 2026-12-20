package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.RepeatableNode;

public class BreakLoopNode extends Node {
    {
        nodeDescription = "Stops the RepeatableNode connected to breakNodeObj by setting that upstream node's breakLoop flag. Uses the connected node itself rather than the input value.";
    }

	public BreakLoopNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Node.class, "breakNodeObj", IOState.INPUT, true));

	}

	@Override
	public void execute() {
		Node node = getAttribute("breakNodeObj").getConnected().parent;

		if (node instanceof RepeatableNode) {
			RepeatableNode rNode = (RepeatableNode) node;
			rNode.breakLoop = true;
			// System.out.println("break");
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputImage").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}