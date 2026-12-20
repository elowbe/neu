package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "max", "maximum", "larger", "greater of" })
public class MathMaxNode extends Node {
    {
        nodeDescription = "Returns the larger of two Double inputs; clears output when either input is missing.";
    }

	public MathMaxNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "input1", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "input2", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "output", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Double input1 = getAttributeValueAs("input1", Double.class);
		Double input2 = getAttributeValueAs("input2", Double.class);


		if (input1 == null || input2 == null) {
			getAttribute("output").setValue(null);
			return;
		}

		double result = Math.max(input1, input2);
		getAttribute("output").setValue(result);
	}
}