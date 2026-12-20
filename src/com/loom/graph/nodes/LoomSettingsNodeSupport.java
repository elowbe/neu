package com.loom.graph.nodes;

import java.net.URI;
import java.nio.file.Path;

import org.json.JSONObject;

import com.loom.LoomSettings;

/** Shared coercion and path helpers for Loom Runtime settings nodes. */
final class LoomSettingsNodeSupport {
	private LoomSettingsNodeSupport() {
	}

	static Path file() {
		return LoomSettings.settingsFilePath().toAbsolutePath().normalize();
	}

	static Path directory() {
		return LoomSettings.userDirectoryPath();
	}

	static JSONObject parseOptionalObject(Object value) {
		if (value == null || value == JSONObject.NULL) {
			return null;
		}
		if (value instanceof JSONObject object) {
			return copy(object);
		}
		String json = value.toString().trim();
		return json.isEmpty() ? null : new JSONObject(json);
	}

	static JSONObject copy(JSONObject object) {
		return new JSONObject(object.toString());
	}

	static String optionalUrl(Object value, String label) {
		if (value == null) {
			return "";
		}
		String url = value.toString().trim();
		if (url.isEmpty()) {
			return "";
		}
		while (url.endsWith("/")) {
			url = url.substring(0, url.length() - 1);
		}
		try {
			URI parsed = URI.create(url);
			String scheme = parsed.getScheme();
			if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
					|| parsed.getHost() == null) {
				throw new IllegalArgumentException();
			}
		} catch (Exception invalid) {
			throw new IllegalArgumentException(label + " must be a valid http:// or https:// URL");
		}
		return url;
	}

	static String ollamaUrl(JSONObject settings) {
		return settings.optString("llm_server_url", settings.optString("ollama_host", ""));
	}

	static String comfyUIUrl(JSONObject settings) {
		return settings.optString("comfy_url", "");
	}
}
