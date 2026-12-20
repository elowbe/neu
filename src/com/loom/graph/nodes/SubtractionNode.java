package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "subtract", "minus", "difference", "-" })
public class SubtractionNode extends BaseMathNode {
    {
        nodeDescription = "Subtracts b from a; outputs zero when either numeric input is missing.";
    }

	public SubtractionNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "a", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "b", IOState.INPUT, true));
	}

	@Override
	public void execute() {
		Double a = Double.valueOf(getAttribute("a").getValue().toString());
		Double b = Double.valueOf(getAttribute("b").getValue().toString());
		if (a != null && b != null) {
			setOutput(a - b);
		} else {
			setOutput(0.0);
		}
	}
}