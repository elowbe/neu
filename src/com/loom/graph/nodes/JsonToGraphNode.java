package com.loom.graph.nodes;

import org.json.JSONException;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Deserializes a graph from JSON in the same shape as {@link Graph#toJSON()} /
 * {@link Graph#fromJSON(JSONObject)} (a root object with a {@code nodes} array).
 */
public class JsonToGraphNode extends Node {
    {
        nodeDescription = "Deserializes a Loom graph JSON object or JSON string containing a nodes array into a new Graph; reports invalid JSON or graph construction errors.";
    }


	public JsonToGraphNode(Graph graph) {
		super(graph);
		this.category = "Graph";

		addAttribute(new Attribute(this, JSONObject.class, "graphJson", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "jsonText", IOState.INPUT, false));
		addAttribute(new Attribute(this, Graph.class, "graph", IOState.OUTPUT, true));
	}

	@Override
	public void execute() {
		JSONObject root = null;
		Object jsonVal = getAttribute("graphJson").getValue();
		if (jsonVal instanceof JSONObject) {
			root = (JSONObject) jsonVal;
		}
		if (root == null) {
			Object textVal = getAttribute("jsonText").getValue();
			if (textVal != null) {
				String text = textVal.toString().trim();
				if (!text.isEmpty()) {
					try {
						root = new JSONObject(text);
					} catch (JSONException e) {
						setAttribute("error", "Invalid JSON: " + e.getMessage());
						getAttribute("graph").setValue(null);
						return;
					}
				}
			}
		}
		if (root == null) {
			setAttribute("error", "Provide graphJson (JSONObject) or non-empty jsonText (String)");
			getAttribute("graph").setValue(null);
			return;
		}
		if (!root.has("nodes")) {
			setAttribute("error", "JSON must contain a \"nodes\" array (same shape as Graph#toJSON)");
			getAttribute("graph").setValue(null);
			return;
		}
		try {
			Graph out = Graph.fromJSON(root);
			getAttribute("graph").setValue(out);
			setAttribute("error", "");
		} catch (Exception e) {
			setAttribute("error", "Graph.fromJSON failed: " + e.getMessage());
			getAttribute("graph").setValue(null);
		}
	}
}
