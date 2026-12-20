package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "radians to degrees", "rad2deg" })
public class ToDegreesNode extends Node {
    {
        nodeDescription = "Converts an angle in radians to degrees using Math.toDegrees.";
    }

	public ToDegreesNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "radians", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "degrees", IOState.OUTPUT, true));

	}

	@Override
	public void execute() {
		Double angle = getAttributeValueAs("radians", Number.class).doubleValue();
		setAttribute("degrees", Math.toDegrees(angle));
	}
}