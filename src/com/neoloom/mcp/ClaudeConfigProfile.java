package com.neoloom.mcp;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A labeled Claude Code config directory (CLAUDE_CONFIG_DIR), e.g. one per
 * Claude account. Saved in Neu's settings under {@link #SETTINGS_KEY}.
 */
public record ClaudeConfigProfile(String id, String label, String path) {

	/** settings.json key holding the user's profiles. */
	public static final String SETTINGS_KEY = "claude_config_dirs";
	/** settings.json key holding the id picked in the AI panel. */
	public static final String SELECTED_SETTING = "claude_config_selected";

	/** The CLI's own config location; always available, never saved. */
	public static final ClaudeConfigProfile DEFAULT = new ClaudeConfigProfile("default", "Default", "");

	public ClaudeConfigProfile {
		id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id.trim();
		path = path == null ? "" : path.trim();
		label = label == null || label.isBlank() ? (path.isEmpty() ? "Default" : path) : label.trim();
	}

	public static ClaudeConfigProfile create(String label, String path) {
		return new ClaudeConfigProfile(null, label, path);
	}

	/** The CLAUDE_CONFIG_DIR to run with, or null for the CLI default. */
	public String configDir() {
		return path.isEmpty() ? null : path;
	}

	/** Reads saved profiles; entries without a path are dropped. */
	public static List<ClaudeConfigProfile> fromJson(JSONArray array) {
		List<ClaudeConfigProfile> profiles = new ArrayList<>();
		for (int i = 0; array != null && i < array.length(); i++) {
			JSONObject entry = array.optJSONObject(i);
			if (entry == null || entry.optString("path", "").isBlank()
					|| DEFAULT.id().equals(entry.optString("id"))) {
				continue;
			}
			profiles.add(new ClaudeConfigProfile(entry.optString("id", null), entry.optString("label", null),
					entry.optString("path")));
		}
		return profiles;
	}

	public static JSONArray toJson(List<ClaudeConfigProfile> profiles) {
		JSONArray array = new JSONArray();
		for (ClaudeConfigProfile profile : profiles) {
			if (profile != DEFAULT && !profile.path().isEmpty()) {
				array.put(new JSONObject().put("id", profile.id()).put("label", profile.label()).put("path",
						profile.path()));
			}
		}
		return array;
	}
}
