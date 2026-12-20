package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Removes duplicate elements while preserving first-seen order. Accepts a
 * {@link JSONArray}, a JSON array string, a {@link Collection}, or a Java array
 * (primitive or reference). {@link JSONObject} and {@link JSONArray} elements
 * are compared by serialized form; other values use type plus {@code toString}.
 */
@NodeAliases({ "unique", "distinct", "dedupe", "remove duplicates" })
public class DedupeArrayNode extends Node {
    {
        nodeDescription = "Removes duplicate values while preserving first-occurrence order in a JSONArray, JSON array string, collection, or Java array; uses serialized JSON identity for JSON values.";
    }


	public DedupeArrayNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_JSON;
		addAttribute(new Attribute(this, Object.class, "array", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "deduped", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object raw = getAttribute("array").getValue();
			if (raw == null) {
				getAttribute("deduped").setValue(null);
				getAttribute("error").setValue("array is null");
				return;
			}
			Object out = dedupe(raw);
			getAttribute("deduped").setValue(out);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("deduped").setValue(null);
			getAttribute("error").setValue(e.getMessage());
		}
	}

	private static Object dedupe(Object raw) throws JSONException {
		if (raw instanceof JSONArray) {
			return dedupeJsonArray((JSONArray) raw);
		}
		if (raw instanceof String) {
			String s = ((String) raw).trim();
			if (s.isEmpty()) {
				return new JSONArray();
			}
			if (!s.startsWith("[")) {
				throw new JSONException("string input must be a JSON array");
			}
			return dedupeJsonArray(new JSONArray(s));
		}
		if (raw instanceof Collection) {
			return dedupeCollection((Collection<?>) raw);
		}
		Class<?> c = raw.getClass();
		if (c.isArray()) {
			return dedupeJavaArray(raw);
		}
		throw new JSONException("unsupported type: " + c.getName()
				+ " (expected JSONArray, JSON array string, Collection, or array)");
	}

	private static JSONArray dedupeJsonArray(JSONArray in) {
		JSONArray out = new JSONArray();
		HashSet<String> seen = new HashSet<>();
		for (int i = 0; i < in.length(); i++) {
			Object el = in.get(i);
			if (seen.add(canonicalKey(el))) {
				out.put(el);
			}
		}
		return out;
	}

	private static ArrayList<Object> dedupeCollection(Collection<?> in) {
		ArrayList<Object> out = new ArrayList<>();
		HashSet<String> seen = new HashSet<>();
		for (Object el : in) {
			if (seen.add(canonicalKey(el))) {
				out.add(el);
			}
		}
		return out;
	}

	private static Object dedupeJavaArray(Object raw) {
		int len = Array.getLength(raw);
		Class<?> ct = raw.getClass().getComponentType();
		ArrayList<Object> kept = new ArrayList<>();
		HashSet<String> seen = new HashSet<>();
		for (int i = 0; i < len; i++) {
			Object el = Array.get(raw, i);
			if (seen.add(canonicalKey(el))) {
				kept.add(el);
			}
		}
		Object out = Array.newInstance(ct, kept.size());
		for (int i = 0; i < kept.size(); i++) {
			Array.set(out, i, kept.get(i));
		}
		return out;
	}

	private static String canonicalKey(Object el) {
		if (el == null || el == JSONObject.NULL) {
			return "\u0000null";
		}
		if (el instanceof JSONObject) {
			return "j:" + ((JSONObject) el).toString();
		}
		if (el instanceof JSONArray) {
			return "a:" + ((JSONArray) el).toString();
		}
		return "o:" + el.getClass().getName() + "\u0001" + el;
	}
}
