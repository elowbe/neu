package com.neoloom.mcp;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.agent.stats.AgentStats;
import com.neoloom.main.NeuFiles;

/**
 * A .neu file the user gave the AI agent as a tool, from Settings > Agent Tools.
 * The agent sees it as an MCP tool named {@link #name()} described by
 * {@link #description()}; its Module Input nodes become the tool's arguments and
 * its Module Output nodes the result. Saved in settings.json under
 * {@link #SETTINGS_KEY}.
 */
public record CustomAgentTool(String id, String name, String path, String description, boolean enabled) {

	/** settings.json key holding the user's agent tools. */
	public static final String SETTINGS_KEY = "agent_tools";

	/** What MCP clients (Claude Code, Codex) accept as a tool name. */
	public static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");

	public CustomAgentTool {
		id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id.trim();
		path = path == null ? "" : path.trim();
		name = name == null || name.isBlank() ? suggestName(path) : name.trim();
		description = description == null ? "" : description.trim();
	}

	public AgentStats.Source usageSource() {
		return AgentStats.Source.tool(id, name, file().getName());
	}

	public File file() {
		return new File(path);
	}

	/** A valid tool name from a file name: "My Blur.neu" becomes "my_blur". */
	public static String suggestName(String path) {
		String base = path == null ? "" : new File(path).getName();
		if (base.toLowerCase(Locale.ROOT).endsWith(".neu")) {
			base = base.substring(0, base.length() - 4);
		}
		return sanitizeName(base);
	}

	/** Lowercases and replaces everything but letters, digits, _ and - with _. */
	public static String sanitizeName(String name) {
		String cleaned = (name == null ? "" : name.trim()).toLowerCase(Locale.ROOT)
				.replaceAll("[^a-z0-9_-]+", "_").replaceAll("_+", "_").replaceAll("^_|_$", "");
		if (cleaned.isEmpty()) {
			cleaned = "neu_tool";
		}
		return cleaned.length() > 64 ? cleaned.substring(0, 64) : cleaned;
	}

	/** Null when {@code name} can be a tool name, else why not. */
	public static String nameProblem(String name) {
		if (name == null || name.isBlank()) {
			return "needs a name";
		}
		return NAME_PATTERN.matcher(name.trim()).matches() ? null
				: "may only use letters, digits, _ and - (at most 64 characters)";
	}

	/** The saved tools, enabled or not; empty when settings cannot be read. */
	public static List<CustomAgentTool> load() {
		try {
			File settings = NeuFiles.settings();
			if (settings.isFile()) {
				JSONObject json = new JSONObject(Files.readString(settings.toPath(), StandardCharsets.UTF_8));
				return fromJson(json.optJSONArray(SETTINGS_KEY));
			}
		} catch (Exception error) {
			error.printStackTrace();
		}
		return List.of();
	}

	/** Reads saved tools; entries without a path are dropped. */
	public static List<CustomAgentTool> fromJson(JSONArray array) {
		List<CustomAgentTool> tools = new ArrayList<>();
		for (int i = 0; array != null && i < array.length(); i++) {
			JSONObject entry = array.optJSONObject(i);
			if (entry == null || entry.optString("path", "").isBlank()) {
				continue;
			}
			String id = entry.optString("id");
			if (id.isBlank()) {
				// Older settings without IDs are loaded independently by the agent and dashboard.
				String key = entry.optString("name") + "\0" + entry.optString("path");
				id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
			}
			tools.add(new CustomAgentTool(id, entry.optString("name", null), entry.optString("path"),
					entry.optString("description", ""), entry.optBoolean("enabled", true)));
		}
		return tools;
	}

	public static JSONArray toJson(List<CustomAgentTool> tools) {
		JSONArray array = new JSONArray();
		for (CustomAgentTool tool : tools) {
			if (!tool.path().isEmpty()) {
				array.put(new JSONObject().put("id", tool.id()).put("name", tool.name()).put("path", tool.path())
						.put("description", tool.description()).put("enabled", tool.enabled()));
			}
		}
		return array;
	}

	// ------------------------------------------------------------------
	// The graph's interface, for the settings page
	// ------------------------------------------------------------------

	private record Cached(long modified, long size, String signature) {
	}

	private static final Map<String, Cached> SIGNATURES = new ConcurrentHashMap<>();

	/**
	 * One line naming the graph's inputs and outputs, e.g. "Inputs: prompt Text,
	 * steps Number  →  Outputs: image Image". Cached by modification time, so it is
	 * cheap to call every frame. Null when the file cannot be read.
	 */
	public static String signature(String path) {
		File file = path == null || path.isBlank() ? null : new File(path.trim());
		if (file == null || !file.isFile()) {
			return null;
		}
		String key = file.getAbsolutePath();
		Cached cached = SIGNATURES.get(key);
		if (cached != null && cached.modified() == file.lastModified() && cached.size() == file.length()) {
			return cached.signature();
		}
		String signature;
		try {
			ModuleCatalog.Module module = ModuleCatalog.parse(file.getParentFile().toPath(), file.toPath(),
					new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8)));
			signature = "Inputs: " + endpoints(module.inputs()) + "   →   Outputs: " + endpoints(module.outputs());
		} catch (Exception error) {
			signature = null;
		}
		SIGNATURES.put(key, new Cached(file.lastModified(), file.length(), signature));
		return signature;
	}

	private static String endpoints(List<ModuleCatalog.Endpoint> endpoints) {
		if (endpoints.isEmpty()) {
			return "none";
		}
		List<String> parts = new ArrayList<>();
		for (ModuleCatalog.Endpoint endpoint : endpoints) {
			parts.add((endpoint.label().isBlank() ? "(unnamed)" : endpoint.label()) + " " + endpoint.type());
		}
		return String.join(", ", parts);
	}
}
