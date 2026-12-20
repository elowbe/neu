package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class IsEmptyNode extends Node {
    {
        nodeDescription = "Returns true when the input string is null, empty, or contains only whitespace.";
    }

	public IsEmptyNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String input =  getAttribute("input").getValue().toString();
		
		boolean result = input == null || input.trim().isEmpty();
		
		getAttribute("output").setValue(result);
	}
}