package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class JsonArrayPutNode extends Node {
    {
        nodeDescription = "Appends value to a JSONArray, parsing a supplied JSON array string when needed, and outputs the updated array. Mutates an existing JSONArray input.";
    }

	public JsonArrayPutNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONArray.class, "updatedJsonArray", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {

		JSONArray jsonArray = null;
		if (getAttribute("jsonArray").getValue() instanceof JSONArray) {
			jsonArray = (JSONArray) getAttribute("jsonArray").getValue();
		} else {
			jsonArray = new JSONArray(getAttribute("jsonArray").getValue().toString());
		}
		Object value = getAttribute("value").getValue();

		jsonArray.put(value);
		setAttribute("updatedJsonArray", jsonArray);
	}
}