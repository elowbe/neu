package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "to text", "stringify", "toString" })
public class ToStringNode extends Node {
    {
        nodeDescription = "Converts an object to text with toString, pretty-printing JSON objects and arrays with four-space indentation.";
    }


	public ToStringNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "output-string", IOState.OUTPUT, false));

	}

	@Override
	public void execute() {
		if (getAttribute("input").getValue() instanceof JSONObject) {
			getAttribute("output-string").setValue(((JSONObject)getAttribute("input").getValue()).toString(4));
		} else if (getAttribute("input").getValue() instanceof JSONArray) {
			getAttribute("output-string").setValue(((JSONArray)getAttribute("input").getValue()).toString(4));
		}else {
			getAttribute("output-string").setValue(getAttribute("input").getValue().toString());

		}

	}

}
