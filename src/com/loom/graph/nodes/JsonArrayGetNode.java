package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class JsonArrayGetNode extends Node {
    {
        nodeDescription = "Reads a nonnegative zero-based item from a JSONArray, List, Java array, or string characters; returns null for an out-of-range index. A String is treated as characters, not parsed as JSON.";
    }

	public JsonArrayGetNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "jsonArray", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "index", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "value", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object input = getAttribute("jsonArray").getValue();
		Integer index = getAttributeValueAs("index", Integer.class);

		if (input != null && index != null) {
			JSONArray jsonArray = null;

			// Convert input to JSONArray if it's not already one
			if (input instanceof JSONArray) {
				jsonArray = (JSONArray) input;
			} else if (input instanceof List) {
				jsonArray = new JSONArray((List<?>) input);
			} else if (input.getClass().isArray()) {
				jsonArray = new JSONArray(input);
			} else if (input instanceof String) {
				// Convert string to array of characters
				String str = (String) input;
				jsonArray = new JSONArray();
				for (char c : str.toCharArray()) {
					jsonArray.put(c);
				}
			} else {
				throw new IllegalArgumentException("Unsupported input type: " + input.getClass().getName());
			}

			if (index >= 0 && index < jsonArray.length()) {
				setAttribute("value", jsonArray.get(index));
			} else {
				setAttribute("value", null);
			}
		} else {
			setAttribute("value", null);
		}
	}
}