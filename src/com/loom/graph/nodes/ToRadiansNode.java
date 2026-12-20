package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "degrees to radians", "deg2rad" })
public class ToRadiansNode extends Node {
    {
        nodeDescription = "Converts an angle in degrees to radians using Math.toRadians.";
    }

	public ToRadiansNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "degrees", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "radians", IOState.OUTPUT, true));

	}

	@Override
	public void execute() {
		Double angle = getAttributeValueAs("degrees", Number.class).doubleValue();
		setAttribute("radians", Math.toRadians(angle));
	}
}