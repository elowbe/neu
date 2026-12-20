package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class NewLineCharacter extends Node {
    {
        nodeDescription = "Outputs a single newline character as a String.";
    }

	String text = "";

	public NewLineCharacter(Graph graph) {
		super(graph);
	
		addAttribute(new Attribute(this, String.class, "new-line", IOState.OUTPUT, false));

	}
	
	@Override
	public void onGraphReset() {
		text = "";
	}

	@Override
	public void execute() {
		
		
		getAttribute("new-line").setValue("\n");

	}

}
