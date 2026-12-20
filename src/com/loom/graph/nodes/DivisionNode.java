package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "divide", "quotient", "ratio", "/" })
public class DivisionNode extends BaseMathNode {
    {
        nodeDescription = "Divides a by b and outputs a Double; returns NaN for a missing operand or division by zero.";
    }

	public DivisionNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "a", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "b", IOState.INPUT, true));
	}

	@Override
	public void execute() {
		Double a = Double.valueOf(getAttribute("a").getValue().toString());
		Double b = Double.valueOf(getAttribute("b").getValue().toString());
		if (a != null && b != null && b != 0) {
			setOutput(a / b);
		} else {
			setOutput(Double.NaN);
		}
	}
}