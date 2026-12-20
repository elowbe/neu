package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.ArrayList;
import java.util.Comparator;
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
 * Sorts a JSON array of JSON objects by a configurable field. {@code sortKey}
 * may use dot notation for nested objects (for example {@code user.name}).
 * {@code descending} false sorts ascending, true sorts descending. Accepts
 * {@link JSONArray} or a JSON array string. Missing sort values are ordered last
 * when ascending (first when descending).
 */
@NodeAliases({ "sort", "order by" })
public class JsonArraySortNode extends Node {
    {
        nodeDescription = "Sorts JSON objects by a named or nested sortKey in ascending or descending order and returns a new JSONArray containing copied objects; rejects non-object array entries.";
    }


	public JsonArraySortNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_JSON;
		addAttribute(new Attribute(this, Object.class, "array", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "sortKey", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "descending", IOState.INPUT, false));
		getAttribute("descending").setValue(false);
		addAttribute(new Attribute(this, JSONArray.class, "sorted", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object raw = getAttribute("array").getValue();
			String rawKey = getAttributeValueAs("sortKey", String.class);
			final String sortKey = rawKey == null ? "" : rawKey.trim();
			if (sortKey.isEmpty()) {
				getAttribute("sorted").setValue(null);
				getAttribute("error").setValue("sortKey must be non-empty");
				return;
			}
			boolean descending = Boolean.TRUE.equals(getAttributeValueAs("descending", Boolean.class));
			JSONArray source = parseArray(raw);
			List<JSONObject> rows = new ArrayList<>();
			for (int i = 0; i < source.length(); i++) {
				Object el = source.get(i);
				if (!(el instanceof JSONObject)) {
					throw new JSONException("array[" + i + "] must be a JSON object, got "
							+ (el == null ? "null" : el.getClass().getSimpleName()));
				}
				rows.add((JSONObject) el);
			}
			Comparator<JSONObject> cmp = (a, b) -> compareAtPath(a, b, sortKey);
			if (descending) {
				cmp = cmp.reversed();
			}
			rows.sort(cmp);
			JSONArray out = new JSONArray();
			for (JSONObject o : rows) {
				out.put(new JSONObject(o.toString()));
			}
			getAttribute("sorted").setValue(out);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("sorted").setValue(null);
			getAttribute("error").setValue(e.getMessage());
		}
	}

	private static int compareAtPath(JSONObject a, JSONObject b, String path) {
		Object va = getByPath(a, path);
		Object vb = getByPath(b, path);
		return compareJsonValues(va, vb);
	}

	private static Object getByPath(JSONObject root, String path) {
		String[] segments = path.split("\\.");
		Object cur = root;
		for (String seg : segments) {
			if (seg.isEmpty()) {
				continue;
			}
			if (isJsonNull(cur)) {
				return null;
			}
			if (!(cur instanceof JSONObject)) {
				return null;
			}
			cur = ((JSONObject) cur).opt(seg);
		}
		return isJsonNull(cur) ? null : cur;
	}

	private static boolean isJsonNull(Object x) {
		return x == null || x == JSONObject.NULL;
	}

	private static int compareJsonValues(Object va, Object vb) {
		boolean aNull = va == null;
		boolean bNull = vb == null;
		if (aNull && bNull) {
			return 0;
		}
		if (aNull) {
			return 1;
		}
		if (bNull) {
			return -1;
		}
		if (va instanceof Number && vb instanceof Number) {
			return Double.compare(((Number) va).doubleValue(), ((Number) vb).doubleValue());
		}
		if (va instanceof Boolean && vb instanceof Boolean) {
			return Boolean.compare((Boolean) va, (Boolean) vb);
		}
		if (va instanceof String && vb instanceof String) {
			return ((String) va).compareTo((String) vb);
		}
		return String.valueOf(va).compareTo(String.valueOf(vb));
	}

	private static JSONArray parseArray(Object raw) throws JSONException {
		if (raw == null) {
			throw new JSONException("array is null");
		}
		if (raw instanceof JSONArray) {
			return (JSONArray) raw;
		}
		if (raw instanceof String) {
			String s = ((String) raw).trim();
			if (s.isEmpty()) {
				return new JSONArray();
			}
			if (!s.startsWith("[")) {
				throw new JSONException("array string must be a JSON array");
			}
			return new JSONArray(s);
		}
		throw new JSONException("array must be JSONArray or JSON array string, got "
				+ raw.getClass().getSimpleName());
	}
}
