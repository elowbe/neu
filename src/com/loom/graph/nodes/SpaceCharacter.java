package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SpaceCharacter extends Node {
    {
        nodeDescription = "Outputs a single space character as a String.";
    }

	String text = "";

	public SpaceCharacter(Graph graph) {
		super(graph);
	
		addAttribute(new Attribute(this, String.class, "space", IOState.OUTPUT, false));

	}
	
	@Override
	public void onGraphReset() {
		text = "";
	}

	@Override
	public void execute() {
		getAttribute("space").setValue(" ");

	}

}
