package com.neoloom.mcp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Recovers tool calls from what local models actually produce: Ollama's native
 * {@code tool_calls} (with arguments as an object or a JSON string), and calls
 * written into the text as {@code <tool_call>} tags (holding JSON, or the
 * {@code <function=name><parameter=key>} XML LFM3 and Qwen3-Coder write), fenced
 * JSON, or bare JSON objects when a model's template does not emit native calls.
 */
public final class ToolCallParser {

	public record Call(String name, JSONObject arguments) {
		public String signature() {
			return name + " " + arguments;
		}
	}

	/** Text calls plus the visible text left once they are removed. */
	public record Extraction(List<Call> calls, String remainingText) {
	}

	private static final Pattern THINK_BLOCK = Pattern.compile("(?is)<think>.*?(</think>|$)");
	private static final Pattern TOOL_CALL_TAG = Pattern.compile("(?is)<tool_call>\\s*(.*?)\\s*(</tool_call>|$)");
	private static final Pattern XML_FUNCTION = Pattern.compile("(?s)<function=([^>\\n]+)>(.*?)(</function>|$)");
	private static final Pattern XML_PARAMETER = Pattern.compile(
			"(?s)<parameter=([^>\\n]+)>\\n?(.*?)\\n?</parameter>");
	private static final Pattern FENCE = Pattern.compile("(?s)```[a-zA-Z0-9_-]*\\s*\\n?(.*?)```");

	private ToolCallParser() {
	}

	/** Parses Ollama's native {@code message.tool_calls}. */
	public static List<Call> fromNative(JSONArray toolCalls, Collection<String> toolNames) {
		List<Call> calls = new ArrayList<>();
		if (toolCalls == null) {
			return calls;
		}
		for (int i = 0; i < toolCalls.length(); i++) {
			JSONObject entry = toolCalls.optJSONObject(i);
			if (entry == null) {
				continue;
			}
			Call call = fromObject(entry, toolNames, true);
			if (call != null) {
				calls.add(call);
			}
		}
		return calls;
	}

	/** Finds calls written into the message text. */
	public static Extraction fromText(String text, Collection<String> toolNames) {
		List<Call> calls = new ArrayList<>();
		if (text == null || text.isBlank()) {
			return new Extraction(calls, "");
		}
		String remaining = stripThinking(text);

		// 1. <tool_call>{...}</tool_call> (Qwen, Hermes and friends) or its XML form.
		Matcher tags = TOOL_CALL_TAG.matcher(remaining);
		StringBuilder withoutTags = new StringBuilder();
		boolean foundTag = false;
		while (tags.find()) {
			List<Call> found = fromJsonText(tags.group(1), toolNames);
			if (found.isEmpty()) {
				found = fromXmlText(tags.group(1), toolNames);
			}
			if (!found.isEmpty()) {
				calls.addAll(found);
				foundTag = true;
				tags.appendReplacement(withoutTags, "");
			}
		}
		tags.appendTail(withoutTags);
		if (foundTag) {
			return new Extraction(calls, withoutTags.toString().trim());
		}

		// 2. Fenced code blocks.
		Matcher fences = FENCE.matcher(remaining);
		StringBuilder withoutFences = new StringBuilder();
		boolean foundFence = false;
		while (fences.find()) {
			List<Call> found = fromJsonText(fences.group(1), toolNames);
			if (!found.isEmpty()) {
				calls.addAll(found);
				foundFence = true;
				fences.appendReplacement(withoutFences, "");
			}
		}
		fences.appendTail(withoutFences);
		if (foundFence) {
			return new Extraction(calls, withoutFences.toString().trim());
		}

		// 3. Bare JSON objects anywhere in the text.
		StringBuilder visible = new StringBuilder();
		int index = 0;
		while (index < remaining.length()) {
			int open = remaining.indexOf('{', index);
			if (open < 0) {
				visible.append(remaining, index, remaining.length());
				break;
			}
			int close = matchingBrace(remaining, open);
			if (close < 0) {
				visible.append(remaining, index, remaining.length());
				break;
			}
			List<Call> found = fromJsonText(remaining.substring(open, close + 1), toolNames);
			if (found.isEmpty()) {
				visible.append(remaining, index, open + 1);
				index = open + 1;
			} else {
				calls.addAll(found);
				visible.append(remaining, index, open);
				index = close + 1;
			}
		}
		return new Extraction(calls, calls.isEmpty() ? remaining.trim() : visible.toString().trim());
	}

	public static String stripThinking(String text) {
		return text == null ? "" : THINK_BLOCK.matcher(text).replaceAll("").trim();
	}

	/**
	 * Maps what a model called a tool onto a real tool name, forgiving the usual
	 * prefixes ("functions.", "neu.", "mcp__neu__") and case or dash slips.
	 */
	public static String resolveName(String name, Collection<String> toolNames) {
		if (name == null) {
			return null;
		}
		String candidate = name.trim();
		if (toolNames.contains(candidate)) {
			return candidate;
		}
		String normalized = candidate.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
		for (String prefix : new String[] { "mcp__neu__", "functions.", "function.", "neu.", "neu__", "neu_",
				"tools.", "tool." }) {
			if (normalized.startsWith(prefix) && normalized.length() > prefix.length()) {
				normalized = normalized.substring(prefix.length());
				break;
			}
		}
		for (String tool : toolNames) {
			if (tool.equalsIgnoreCase(normalized)) {
				return tool;
			}
		}
		return null;
	}

	private static List<Call> fromJsonText(String json, Collection<String> toolNames) {
		List<Call> calls = new ArrayList<>();
		String trimmed = json == null ? "" : json.trim();
		if (trimmed.isEmpty()) {
			return calls;
		}
		Object parsed;
		try {
			parsed = new org.json.JSONTokener(trimmed).nextValue();
		} catch (RuntimeException e) {
			return calls;
		}
		if (parsed instanceof JSONArray array) {
			for (int i = 0; i < array.length(); i++) {
				JSONObject entry = array.optJSONObject(i);
				Call call = entry == null ? null : fromObject(entry, toolNames, false);
				if (call != null) {
					calls.add(call);
				}
			}
		} else if (parsed instanceof JSONObject object) {
			JSONArray nested = object.optJSONArray("tool_calls");
			if (nested != null) {
				calls.addAll(fromNative(nested, toolNames));
			} else {
				Call call = fromObject(object, toolNames, false);
				if (call != null) {
					calls.add(call);
				}
			}
		}
		return calls;
	}

	/**
	 * Parses {@code <function=name><parameter=key>value</parameter></function>}.
	 * Chat templates write strings raw and everything else as JSON, so a value is
	 * JSON only when it reads as JSON other than a bare string.
	 */
	private static List<Call> fromXmlText(String xml, Collection<String> toolNames) {
		List<Call> calls = new ArrayList<>();
		Matcher functions = XML_FUNCTION.matcher(xml == null ? "" : xml);
		while (functions.find()) {
			String name = resolveName(functions.group(1), toolNames);
			if (name == null) {
				continue;
			}
			JSONObject arguments = new JSONObject();
			Matcher parameters = XML_PARAMETER.matcher(functions.group(2));
			while (parameters.find()) {
				arguments.put(parameters.group(1).trim(), xmlValue(parameters.group(2)));
			}
			calls.add(new Call(name, arguments));
		}
		return calls;
	}

	static Object xmlValue(String text) {
		String trimmed = text.trim();
		if (!trimmed.isEmpty() && !trimmed.startsWith("\"")) {
			try {
				org.json.JSONTokener tokener = new org.json.JSONTokener(trimmed);
				Object parsed = tokener.nextValue();
				boolean whole = tokener.nextClean() == 0;
				if (whole && (parsed instanceof JSONObject || parsed instanceof JSONArray || parsed instanceof Boolean
						|| parsed instanceof Number || JSONObject.NULL.equals(parsed))) {
					return parsed;
				}
			} catch (RuntimeException ignored) {
				// A plain string.
			}
		}
		return text;
	}

	/**
	 * Accepts {"name","arguments"}, {"tool","args"}, {"function":{"name","arguments"}}
	 * and similar. Text-mode objects must name a known tool, so ordinary JSON in a
	 * reply is not mistaken for a call.
	 */
	private static Call fromObject(JSONObject object, Collection<String> toolNames, boolean trusted) {
		JSONObject source = object.optJSONObject("function") != null ? object.getJSONObject("function") : object;
		String rawName = firstString(source, "name", "tool", "tool_name", "function");
		String name = resolveName(rawName, toolNames);
		if (name == null) {
			if (!trusted || rawName == null) {
				return null;
			}
			// Keep unknown native calls so the model hears the name was wrong.
			name = rawName;
		}
		Object rawArguments = null;
		for (String key : new String[] { "arguments", "parameters", "args", "input", "params" }) {
			if (source.has(key)) {
				rawArguments = source.get(key);
				break;
			}
		}
		return new Call(name, coerceArguments(rawArguments));
	}

	static JSONObject coerceArguments(Object raw) {
		if (raw instanceof JSONObject object) {
			return object;
		}
		if (raw instanceof String text && !text.isBlank()) {
			try {
				Object parsed = new org.json.JSONTokener(text.trim()).nextValue();
				if (parsed instanceof JSONObject object) {
					return object;
				}
			} catch (RuntimeException ignored) {
				// Not JSON; fall through.
			}
		}
		return new JSONObject();
	}

	private static String firstString(JSONObject object, String... keys) {
		for (String key : keys) {
			Object value = object.opt(key);
			if (value instanceof String text && !text.isBlank()) {
				return text;
			}
		}
		return null;
	}

	/** Index of the brace closing the one at {@code open}, honoring JSON strings. */
	static int matchingBrace(String text, int open) {
		int depth = 0;
		boolean inString = false;
		for (int i = open; i < text.length(); i++) {
			char c = text.charAt(i);
			if (inString) {
				if (c == '\\') {
					i++;
				} else if (c == '"') {
					inString = false;
				}
			} else if (c == '"') {
				inString = true;
			} else if (c == '{') {
				depth++;
			} else if (c == '}') {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}
}
