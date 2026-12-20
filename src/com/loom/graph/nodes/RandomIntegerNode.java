package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "random int", "dice", "random whole number" })
public class RandomIntegerNode extends BaseRandomNode {
    {
        nodeDescription = "Generates a uniformly distributed integer between min and max inclusive using Java Random; writes the integer to the inherited output terminal.";
    }

	public RandomIntegerNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "min", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "max", IOState.INPUT, true));
		getAttribute("max").setValue(Integer.MAX_VALUE - 1);
	}

	@Override
	public void execute() {

		initializeRandom();
		int min = Math.toIntExact(Math.round(Double.valueOf(getAttribute("min").getValue().toString())));
		int max = Math.toIntExact(Math.round(Double.valueOf(getAttribute("max").getValue().toString())));
		if (min <= max) {
			int result = random.nextInt(max - min + 1) + min;
			getAttribute("output").setValue(result);
		} else {
			getAttribute("output").setValue(null);
		}
	}
}