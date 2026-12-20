package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "constant", "number constant", "literal", "value" })
public class NumberNode extends Node {
    {
        nodeDescription = "Passes a numeric value to a Double output, defaulting to zero when no value is available.";
    }

	public NumberNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
	}

	protected void setOutput(double result) {
		getAttribute("output").setValue(result);
	}

	@Override
	public void execute() {
		Double value = Double.valueOf(getAttribute("value").getValue().toString());

		if (value != null) {
			setOutput(value);
		} else {
			setOutput(0.0);
		}
	}
}