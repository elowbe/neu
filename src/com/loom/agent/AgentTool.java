package com.loom.agent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * A tool the graph offers to the chat agent. Parsed from JSON in any of the common
 * shapes:
 *
 * <pre>
 * {"name": "...", "description": "...", "parameters": {JSON Schema}}           plain / Ollama
 * {"type": "function", "function": {"name": ..., "parameters": ...}}            OpenAI
 * {"name": "...", "input_schema": {...}}                                         Anthropic
 * {"name": "...", "inputSchema": {...}}                                          MCP
 * </pre>
 *
 * A single object, an array of them, or {@code {"tools": [...]}} are all accepted.
 */
public record AgentTool(String name, String description, JSONObject inputSchema) {

	private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

	public AgentTool {
		description = description == null ? "" : description.trim();
		inputSchema = normalizeSchema(inputSchema);
	}

	/** OpenAI/Ollama function-tool form. */
	public JSONObject toFunctionJson() {
		JSONObject function = new JSONObject().put("name", name).put("description", description).put("parameters",
				inputSchema);
		return new JSONObject().put("type", "function").put("function", function);
	}

	/** MCP tools/list entry. */
	public JSONObject toMcpJson() {
		return new JSONObject().put("name", name).put("description", description).put("inputSchema", inputSchema);
	}

	/**
	 * Parses tool definitions from a JSONArray, JSONObject or JSON text.
	 *
	 * @throws IllegalArgumentException with a readable message for malformed input
	 */
	public static List<AgentTool> parseAll(Object value) {
		List<AgentTool> tools = new ArrayList<>();
		if (value == null || value == JSONObject.NULL) {
			return tools;
		}
		Object parsed = value;
		if (value instanceof String text) {
			if (text.isBlank()) {
				return tools;
			}
			try {
				parsed = new JSONTokener(text.trim()).nextValue();
			} catch (RuntimeException e) {
				throw new IllegalArgumentException("tools is not valid JSON: " + e.getMessage());
			}
			if (!(parsed instanceof JSONArray) && !(parsed instanceof JSONObject)) {
				throw new IllegalArgumentException("tools is not valid JSON: expected an array of tool definitions");
			}
		}
		JSONArray array;
		if (parsed instanceof JSONArray list) {
			array = list;
		} else if (parsed instanceof JSONObject object) {
			array = object.optJSONArray("tools");
			if (array == null) {
				array = new JSONArray().put(object);
			}
		} else {
			throw new IllegalArgumentException("tools must be a JSON array of tool definitions");
		}
		Set<String> seen = new LinkedHashSet<>();
		for (int i = 0; i < array.length(); i++) {
			JSONObject entry = array.optJSONObject(i);
			if (entry == null) {
				throw new IllegalArgumentException("tools[" + i + "] is not a JSON object");
			}
			AgentTool tool = parse(entry, i);
			if (!seen.add(tool.name())) {
				throw new IllegalArgumentException("tool \"" + tool.name() + "\" is defined twice");
			}
			tools.add(tool);
		}
		return tools;
	}

	private static AgentTool parse(JSONObject entry, int index) {
		JSONObject source = entry.optJSONObject("function") != null ? entry.optJSONObject("function") : entry;
		String name = source.optString("name", "").trim();
		if (!NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("tools[" + index + "] needs a \"name\" of letters, digits, _ or - "
					+ "(at most 64 characters), got \"" + name + "\"");
		}
		JSONObject schema = firstObject(source, "parameters", "input_schema", "inputSchema", "schema");
		return new AgentTool(name, source.optString("description", ""), schema);
	}

	private static JSONObject firstObject(JSONObject json, String... keys) {
		for (String key : keys) {
			JSONObject value = json.optJSONObject(key);
			if (value != null) {
				return value;
			}
		}
		return null;
	}

	/** Providers require an object schema; tools without one take no arguments. */
	private static JSONObject normalizeSchema(JSONObject schema) {
		JSONObject result = schema == null ? new JSONObject() : new JSONObject(schema.toString());
		if (!result.has("type")) {
			result.put("type", "object");
		}
		if ("object".equals(result.optString("type")) && !result.has("properties")) {
			result.put("properties", new JSONObject());
		}
		return result;
	}
}
