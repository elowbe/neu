package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "compare numbers", "greater than", "less than", "equal", ">", "<", ">=", "<=" })
public class NumericComparisonNode extends Node {
    {
        nodeDescription = "Compares two Double values with Double.compare and returns separate lessThan, equal, and greaterThan flags.";
    }

	public NumericComparisonNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "value1", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "value2", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "lessThan", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "equal", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "greaterThan", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {

		Double value1 = Double.valueOf(getAttribute("value1").getValue().toString());
		Double value2 = Double.valueOf(getAttribute("value2").getValue().toString());
		if (value1 != null && value2 != null) {
			int comparison = Double.compare(value1, value2);
			getAttribute("lessThan").setValue(comparison < 0);
			getAttribute("equal").setValue(comparison == 0);
			getAttribute("greaterThan").setValue(comparison > 0);
		} else {
			getAttribute("lessThan").setValue(null);
			getAttribute("equal").setValue(null);
			getAttribute("greaterThan").setValue(null);
		}
	}
}