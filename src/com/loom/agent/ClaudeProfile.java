package com.loom.agent;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.LoomSettings;

/**
 * A Claude Code config directory (CLAUDE_CONFIG_DIR), i.e. one Claude login. The
 * list is shared with the host app's AI panel through the {@code claude_config_dirs}
 * entry of settings.json.
 */
public record ClaudeProfile(String id, String label, String path) {

	public static final String SETTINGS_KEY = "claude_config_dirs";
	public static final String SELECTED_SETTING = "claude_config_selected";
	public static final ClaudeProfile DEFAULT = new ClaudeProfile("default", "Default", "");

	public ClaudeProfile {
		path = path == null ? "" : path.trim();
		id = id == null || id.isBlank() ? (path.isEmpty() ? "default" : normalize(path)) : id.trim();
		label = label == null || label.isBlank() ? (path.isEmpty() ? "Default" : new File(path).getName()) : label.trim();
	}

	/** The directory to run with, or null for the CLI's own default. */
	public String configDir() {
		return path.isEmpty() ? null : normalize(path);
	}

	public boolean isDefault() {
		return path.isEmpty();
	}

	public JSONObject toJson() {
		return new JSONObject().put("id", id).put("label", label).put("path", path);
	}

	public static ClaudeProfile fromJson(JSONObject json) {
		return json == null ? DEFAULT
				: new ClaudeProfile(json.optString("id", null), json.optString("label", null), json.optString("path"));
	}

	/** Default first, then the profiles saved in the app settings. */
	public static List<ClaudeProfile> saved() {
		List<ClaudeProfile> profiles = new ArrayList<>();
		profiles.add(DEFAULT);
		try {
			JSONObject settings = LoomSettings.load(LoomSettings.settingsFilePath());
			JSONArray array = settings.optJSONArray(SETTINGS_KEY);
			for (int i = 0; array != null && i < array.length(); i++) {
				JSONObject entry = array.optJSONObject(i);
				if (entry != null && !entry.optString("path", "").isBlank()
						&& !DEFAULT.id().equals(entry.optString("id"))) {
					profiles.add(fromJson(entry));
				}
			}
		} catch (RuntimeException e) {
			// Unreadable settings: the default profile still works.
		}
		return profiles;
	}

	/** The profile picked in the host app's AI panel, if any. */
	public static String selectedId() {
		try {
			return LoomSettings.load(LoomSettings.settingsFilePath()).optString(SELECTED_SETTING, null);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * Finds {@code value} (an id, label or directory) among {@code known}; an unknown
	 * value is taken as a directory path. Blank gives null.
	 */
	public static ClaudeProfile resolve(String value, List<ClaudeProfile> known) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String v = value.trim();
		for (ClaudeProfile profile : known) {
			if (profile.id().equals(v) || profile.label().equalsIgnoreCase(v)) {
				return profile;
			}
		}
		String path = v.startsWith("~/") ? System.getProperty("user.home") + v.substring(1) : v;
		String normalized = normalize(path);
		for (ClaudeProfile profile : known) {
			if (!profile.isDefault() && normalize(profile.path()).equals(normalized)) {
				return profile;
			}
		}
		return new ClaudeProfile(null, null, path);
	}

	private static String normalize(String path) {
		return new File(path.trim()).getAbsoluteFile().toPath().normalize().toString();
	}
}
