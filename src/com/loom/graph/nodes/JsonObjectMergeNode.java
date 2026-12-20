package com.loom.graph.nodes;

import org.json.JSONException;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Shallow-merges two JSON objects into one. Starts from a copy of {@code base},
 * then applies every key from {@code overlay}; duplicate keys take {@code overlay}'s
 * values. Accepts {@link JSONObject} or JSON object text.
 */
public class JsonObjectMergeNode extends Node {
    {
        nodeDescription = "Shallow-merges two JSON objects or object strings into a new object; overlay keys replace base keys without recursively merging nested objects.";
    }


	public JsonObjectMergeNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_JSON;
		addAttribute(new Attribute(this, Object.class, "base", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "overlay", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "merged", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object baseRaw = getAttribute("base").getValue();
			Object overlayRaw = getAttribute("overlay").getValue();

			if (baseRaw == null && overlayRaw == null) {
				getAttribute("merged").setValue(null);
				getAttribute("error").setValue("base and overlay cannot both be null");
				return;
			}

			JSONObject base = baseRaw == null ? new JSONObject() : parseObject(baseRaw, "base");
			JSONObject overlay = overlayRaw == null ? new JSONObject() : parseObject(overlayRaw, "overlay");

			JSONObject out = new JSONObject(base.toString());
			for (String key : overlay.keySet()) {
				out.put(key, overlay.get(key));
			}
			getAttribute("merged").setValue(out);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("merged").setValue(null);
			getAttribute("error").setValue(e.getMessage());
		}
	}

	private static JSONObject parseObject(Object raw, String label) throws JSONException {
		if (raw instanceof JSONObject) {
			return (JSONObject) raw;
		}
		if (raw instanceof String) {
			String s = ((String) raw).trim();
			if (s.isEmpty()) {
				return new JSONObject();
			}
			return new JSONObject(s);
		}
		throw new JSONException(label + " must be a JSONObject or JSON object string, got "
				+ raw.getClass().getSimpleName());
	}
}
