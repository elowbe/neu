package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.lang.reflect.Array;
import java.util.Collection;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Concatenates two sequences in order: all elements of {@code first}, then all
 * elements of {@code second}. Each input may be a {@link JSONArray}, a JSON array
 * string, a {@link Collection}, a Java array, or a scalar (one element). A null
 * input is treated as an empty sequence.
 */
@NodeAliases({ "concat lists", "merge lists", "concatenate arrays" })
public class CombineArraysNode extends Node {
    {
        nodeDescription = "Concatenates two sequences into a new JSONArray. Accepts JSON arrays or array strings, collections, Java arrays, and scalar values; skips missing inputs and preserves first-then-second order.";
    }


	public CombineArraysNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_JSON;
		addAttribute(new Attribute(this, Object.class, "first", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "second", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "combined", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object a = getAttribute("first").getValue();
			Object b = getAttribute("second").getValue();
			JSONArray out = new JSONArray();
			if (!isMissingSequence(a)) {
				appendSequence(a, out);
			}
			if (!isMissingSequence(b)) {
				appendSequence(b, out);
			}
			getAttribute("combined").setValue(out);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("combined").setValue(null);
			getAttribute("error").setValue(e.getMessage());
		}
	}

	private static boolean isMissingSequence(Object o) {
		return o == null || o == JSONObject.NULL;
	}

	private static void appendSequence(Object seq, JSONArray out) throws JSONException {
		if (seq instanceof JSONArray) {
			JSONArray arr = (JSONArray) seq;
			for (int i = 0; i < arr.length(); i++) {
				out.put(arr.get(i));
			}
			return;
		}
		if (seq instanceof String) {
			String s = ((String) seq).trim();
			if (s.isEmpty()) {
				return;
			}
			if (s.startsWith("[")) {
				JSONArray arr = new JSONArray(s);
				for (int i = 0; i < arr.length(); i++) {
					out.put(arr.get(i));
				}
				return;
			}
			out.put(seq);
			return;
		}
		if (seq instanceof Collection) {
			for (Object o : (Collection<?>) seq) {
				out.put(o);
			}
			return;
		}
		if (seq.getClass().isArray()) {
			int n = Array.getLength(seq);
			for (int i = 0; i < n; i++) {
				out.put(Array.get(seq, i));
			}
			return;
		}
		out.put(seq);
	}
}
