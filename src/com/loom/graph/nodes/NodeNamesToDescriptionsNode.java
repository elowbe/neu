package com.loom.graph.nodes;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Resolves a sequence of node type names to {@link NodeLoader#getNodeIODetails(String)}
 * text. Each node’s details are collapsed to a single line; lines are separated by
 * {@code '\n'}. {@code nodeNames} may be a {@link JSONArray}, a JSON array string, a
 * {@link Collection}, a Java array, or a plain {@link String} split on commas and/or
 * newlines. Simple names without the {@code Node} suffix are tried again with that
 * suffix appended.
 */
public class NodeNamesToDescriptionsNode extends Node {
    {
        nodeDescription = "Resolves a list or text collection of node names and returns each type's NodeLoader description and terminal details collapsed onto one line; unresolved names are skipped.";
    }


	public NodeNamesToDescriptionsNode(Graph graph) {
		super(graph);
		category = "DOCUMENTATION";
		addAttribute(new Attribute(this, Object.class, "nodeNames", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "descriptions", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object raw = getAttribute("nodeNames").getValue();
			List<String> names = parseNames(raw);
			if (names.isEmpty()) {
				getAttribute("descriptions").setValue("");
				getAttribute("error").setValue(null);
				return;
			}
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < names.size(); i++) {
				if (i > 0) {
					sb.append('\n');
				}
				String token = names.get(i);
				try {
					Class<?> cls = resolveNodeClass(token);
					String detail = NodeLoader.getNodeIODetails(cls.getName());
					sb.append(toSingleLine(detail));
				} catch (Exception ex) {
					ex.printStackTrace();
					//sb.append("Error (").append(token).append("): ").append(ex.getMessage());
				}
			}
			getAttribute("descriptions").setValue(sb.toString());
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("descriptions").setValue(null);
			getAttribute("error").setValue(e.getMessage());
		}
	}

	private static String toSingleLine(String multiline) {
		return multiline.replace('\r', '\n').replace("\n", " ").replaceAll(" +", " ").trim();
	}

	private static Class<?> resolveNodeClass(String token) throws ClassNotFoundException {
		String t = token.trim();
		if (t.isEmpty()) {
			throw new ClassNotFoundException("empty node name");
		}
		try {
			return NodeLoader.findNodeClass(t);
		} catch (ClassNotFoundException e) {
			if (!t.contains(".") && !t.endsWith("Node")) {
				try {
				return NodeLoader.findNodeClass(t + "Node");
				}catch(Exception ee) {
					ee.printStackTrace();
				}
			}
			throw e;
		}
	}

	private static List<String> parseNames(Object raw) throws JSONException {
		List<String> out = new ArrayList<>();
		if (raw == null || raw == JSONObject.NULL) {
			return out;
		}
		if (raw instanceof JSONArray) {
			JSONArray arr = (JSONArray) raw;
			for (int i = 0; i < arr.length(); i++) {
				if (!arr.isNull(i)) {
					String s = String.valueOf(arr.get(i)).trim();
					if (!s.isEmpty()) {
						out.add(s);
					}
				}
			}
			return out;
		}
		if (raw instanceof String) {
			String s = ((String) raw).trim();
			if (s.isEmpty()) {
				return out;
			}
			if (s.startsWith("[")) {
				return parseNames(new JSONArray(s));
			}
			for (String part : s.split("[\\n,]+")) {
				String p = part.trim();
				if (!p.isEmpty()) {
					out.add(p);
				}
			}
			return out;
		}
		if (raw instanceof Collection) {
			for (Object o : (Collection<?>) raw) {
				if (o != null && o != JSONObject.NULL) {
					String s = String.valueOf(o).trim();
					if (!s.isEmpty()) {
						out.add(s);
					}
				}
			}
			return out;
		}
		Class<?> c = raw.getClass();
		if (c.isArray()) {
			int n = Array.getLength(raw);
			for (int i = 0; i < n; i++) {
				Object o = Array.get(raw, i);
				if (o != null && o != JSONObject.NULL) {
					String s = String.valueOf(o).trim();
					if (!s.isEmpty()) {
						out.add(s);
					}
				}
			}
			return out;
		}
		throw new JSONException("nodeNames must be JSONArray, JSON array string, Collection, array, or delimited String; got "
				+ c.getName());
	}
}
