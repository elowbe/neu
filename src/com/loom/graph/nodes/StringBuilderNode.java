package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StringBuilderNode extends Node {
    {
        nodeDescription = "Maintains text across repeated executions, prepending prepend and appending append each time; clears its accumulated text on graph reset.";
    }

	String text = "";

	public StringBuilderNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "prepend", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "append", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));

	}
	
	@Override
	public void onGraphReset() {
		text = "";
	}

	@Override
	public void execute() {
		// TODO Auto-generated method stub
		String pre = getAttribute("prepend").getValue().toString();
		if (pre != null) {
			text = pre + text;
		}
		String post = getAttribute("append").getValue().toString();
		if (post != null) {
			text = text + post;
		}
		
		getAttribute("output").setValue(text);

	}

}
