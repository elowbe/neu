package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "if", "else", "condition", "conditional", "ternary", "switch", "branch", "choose" })
public class IfNode extends Node {
    {
        nodeDescription = "Selects trueValue or falseValue according to the Boolean condition and outputs its negation on else; the selected value may be any object.";
    }

	public IfNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Boolean.class, "condition", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "trueValue", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "falseValue", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "else", IOState.OUTPUT, false));
	}

	@Override
	public boolean isReady() {
		// TODO Auto-generated method stub
		return super.isReady();
	}

	@Override
	public void execute() {
		Boolean condition = getAttributeValueAs("condition", Boolean.class);
		Object trueValue = getAttribute("trueValue").getValue();
		Object falseValue = getAttribute("falseValue").getValue();

		if (condition != null) {
			getAttribute("output").setValue(condition ? trueValue : falseValue);
		} else {
			getAttribute("output").setValue(null);
		}
		getAttribute("else").setValue(!condition);
	}
}