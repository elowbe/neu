package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Converts a URL query string into a JSON object.
 * 
 * Input: "foo=bar&baz=qux&items=1&items=2"
 * Output: {"foo": "bar", "baz": "qux", "items": ["1", "2"]}
 * 
 * Features:
 * - Handles URL-encoded values (decodes %20, %3D, etc.)
 * - Supports multiple values for same key (converts to array)
 * - Handles keys without values (e.g., "flag" becomes {"flag": ""})
 * - Strips leading "?" if present
 */
public class QueryStringToJsonNode extends Node {
    {
        nodeDescription = "Parses an optional leading-? URL query string into a JSONObject, URL-decodes keys and values, treats missing values as empty strings, and collects repeated keys into arrays.";
    }


	public QueryStringToJsonNode(Graph graph) {
		super(graph);

		// Input: the query string (with or without leading "?")
		addAttribute(new Attribute(this, String.class, "queryString", IOState.INPUT, true));
		
		// Output: parsed JSON object
		addAttribute(new Attribute(this, Object.class, "json", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			String queryString = getAttributeValueAs("queryString", String.class);
			
			if (queryString == null || queryString.isBlank()) {
				getAttribute("json").setValue(new JSONObject());
				return;
			}

			// Strip leading "?" if present
			if (queryString.startsWith("?")) {
				queryString = queryString.substring(1);
			}

			JSONObject result = parseQueryString(queryString);
			getAttribute("json").setValue(result);

		} catch (Exception e) {
			getAttribute("error").setValue("Failed to parse query string: " + e.getMessage());
			e.printStackTrace();
		}
	}

	private JSONObject parseQueryString(String queryString) {
		JSONObject result = new JSONObject();

		if (queryString == null || queryString.isEmpty()) {
			return result;
		}

		String[] pairs = queryString.split("&");
		
		for (String pair : pairs) {
			if (pair.isEmpty()) {
				continue;
			}

			String key;
			String value;

			int equalsIndex = pair.indexOf('=');
			if (equalsIndex == -1) {
				// Key without value: "flag" -> {"flag": ""}
				key = decodeValue(pair);
				value = "";
			} else if (equalsIndex == 0) {
				// Malformed: "=value" - skip
				continue;
			} else {
				key = decodeValue(pair.substring(0, equalsIndex));
				value = decodeValue(pair.substring(equalsIndex + 1));
			}

			if (key.isEmpty()) {
				continue;
			}

			// Handle multiple values for same key
			if (result.has(key)) {
				Object existing = result.get(key);
				if (existing instanceof JSONArray) {
					((JSONArray) existing).put(value);
				} else {
					// Convert to array
					JSONArray array = new JSONArray();
					array.put(existing);
					array.put(value);
					result.put(key, array);
				}
			} else {
				result.put(key, value);
			}
		}

		return result;
	}

	private String decodeValue(String value) {
		try {
			return URLDecoder.decode(value, StandardCharsets.UTF_8);
		} catch (Exception e) {
			// If decoding fails, return original value
			return value;
		}
	}
}
