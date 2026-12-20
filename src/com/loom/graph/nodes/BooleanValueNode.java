package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class BooleanValueNode extends Node {
    {
        nodeDescription = "Converts the value input using Loom's Boolean conversion rules and passes it to output.";
    }


	public BooleanValueNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Boolean.class, "value", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Boolean inputValue = getAttributeValueAs("value", Boolean.class);

		getAttribute("output").setValue(inputValue);

	}
}