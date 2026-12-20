package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "multiply", "times", "product", "*" })
public class MultiplicationNode extends BaseMathNode {
    {
        nodeDescription = "Multiplies numeric inputs a and b; outputs zero if either input is missing.";
    }

	public MultiplicationNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "a", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "b", IOState.INPUT, true));
	}

	@Override
	public void execute() {
		Double a = getAttributeValueAs("a", Double.class);
		Double b =  getAttributeValueAs("b", Double.class);
		if (a != null && b != null) {
			setOutput(a * b);
		} else {
			setOutput(0.0);
		}
	}
}