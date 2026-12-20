package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.ArrayList;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.RepeatableNode;

@NodeAliases({ "loop", "repeat", "times loop", "for loop" })
public class RepeatNode extends RepeatableNode {
    {
        nodeDescription = "Runs downstream nodes for the specified number of iterations, exposing the zero-based iteration counter and marking complete on the last iteration.";
    }

	public RepeatNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "iterations", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "complete", IOState.OUTPUT, false));
		async = false;
	}

	@Override
	public void reset() {
		// TODO Auto-generated method stub
		super.reset();
	}

	int iterations;

	@Override
	public void execute() {

		if (getAttribute("iterations").getValue() instanceof Number) {
			iterations = ((Number) getAttribute("iterations").getValue()).intValue();
		}
		
		getAttribute("complete").setValue(iterationIndex >= iterations -1);

		super.execute();
	}

	@Override
	public boolean canRepeat() {
		// TODO Auto-generated method stub
		return iterationIndex < iterations;
	}

}