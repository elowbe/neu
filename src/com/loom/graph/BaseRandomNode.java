package com.loom.graph;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.util.Random;

public abstract class BaseRandomNode extends Node {
    {
        nodeDescription = "Base for random-number nodes, providing a Java Random generator and shared Double output; subclasses choose the distribution.";
    }

	protected Random random;

	public BaseRandomNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "output", IOState.OUTPUT, false));
		random = new Random();
	}

	protected void initializeRandom() {
	}
}