package com.loom.graph.nodes;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/** Serializes a {@link JSONObject} to compact single-line JSON text (inverse of {@link TextToJSONNode}). */
public class JSONObjectToOneLineStringNode extends Node {
    {
        nodeDescription = "Serializes a JSONObject to compact one-line JSON text; rejects other runtime input types.";
    }


	public JSONObjectToOneLineStringNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONObject.class, "json", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "text", IOState.OUTPUT, true));
	}

	@Override
	public void execute() {
		Object value = getAttribute("json").getValue();
		if (value == null) {
			getAttribute("text").setValue(null);
			return;
		}
		if (!(value instanceof JSONObject)) {
			System.err.println("JSONObjectToOneLineStringNode: expected JSONObject, got "
					+ value.getClass().getName());
			getAttribute("text").setValue(null);
			return;
		}
		getAttribute("text").setValue(((JSONObject) value).toString());
	}
}
