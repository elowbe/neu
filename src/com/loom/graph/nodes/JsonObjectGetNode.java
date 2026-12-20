package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

@NodeAliases({ "get key", "get field", "property", "read json" })
public class JsonObjectGetNode extends Node {
    {
        nodeDescription = "Reads a key from a JSONObject or JSON object string; outputs the value when present and an empty string when absent.";
    }

	public JsonObjectGetNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONObject.class, "jsonObject", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "value", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		JSONObject jsonObject = null;
		if (getAttribute("jsonObject").getValue() instanceof JSONObject) {
			jsonObject = (JSONObject) getAttribute("jsonObject").getValue();
		} else {
			jsonObject = new JSONObject(getAttribute("jsonObject").getValue().toString());
		}
		String key = (String) getAttribute("key").getValue();

		if (jsonObject.has(key)) {
			setAttribute("value", jsonObject.get(key));
		} else {
			setAttribute("value", "");
		}
	}
}