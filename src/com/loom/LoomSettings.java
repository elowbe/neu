package com.loom;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import org.json.JSONException;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.Env;
import com.loom.comfyui.LoomComfyUI;
import com.loom.ollama.OllamaUtility;

public final class LoomSettings {
	private static final int DEFAULT_COMFY_PORT = 8188;
	private static final String DEFAULT_COMFY_URL = LoomComfyUI.DEFAULT_COMFY_URL;
	private static final String DEFAULT_OLLAMA_HOST = "http://localhost:11434";

	private LoomSettings() {
	}

	public static synchronized JSONObject loadOrCreate() {
		Path settingsPath = settingsFilePath();
		if (!Files.exists(settingsPath)) {
			JSONObject defaults = defaultSettings();
			save(defaults);
			return defaults;
		}
		return load(settingsPath);
	}

	public static synchronized JSONObject load(Path settingsPath) {
		if (settingsPath == null || !Files.exists(settingsPath)) {
			return defaultSettings();
		}
		JSONObject loaded = new JSONObject(FileLoader.loadExternalFile(settingsPath.toString()));
		boolean changed = false;
		if (!loaded.has("comfy_url") && loaded.has("comfy_relay_host")) {
			loaded.put("comfy_url", migrateLegacyComfyUrl(
					loaded.optString("comfy_relay_host", DEFAULT_COMFY_URL)));
			changed = true;
		} else if (!loaded.has("comfy_url") && loaded.has("comfy_port")) {
			loaded.put("comfy_url", "http://localhost:"
					+ loaded.optInt("comfy_port", DEFAULT_COMFY_PORT));
			changed = true;
		}
		if (loaded.has("comfy_relay_host")) {
			loaded.remove("comfy_relay_host");
			changed = true;
		}
		if (!loaded.has("llm_server_url") && loaded.has("ollama_host")) {
			loaded.put("llm_server_url", loaded.optString("ollama_host", DEFAULT_OLLAMA_HOST));
			changed = true;
		}
		JSONObject defaults = defaultSettings();
		for (String key : defaults.keySet()) {
			if (!loaded.has(key)) {
				loaded.put(key, defaults.get(key));
				changed = true;
			}
		}
		String llmServerUrl = stripTrailingSlash(loaded.optString("llm_server_url", DEFAULT_OLLAMA_HOST));
		if (!llmServerUrl.equals(stripTrailingSlash(loaded.optString("ollama_host", "")))) {
			loaded.put("ollama_host", llmServerUrl);
			changed = true;
		}
		if (changed) {
			save(loaded);
		}
		return loaded;
	}

	/** Change only the requested preferences. Never overwrite a file we couldn't read. */
	public static synchronized void edit(Consumer<JSONObject> change) {
		Path settingsPath = settingsFilePath();
		JSONObject settings;
		try {
			settings = Files.notExists(settingsPath) ? new JSONObject() : new JSONObject(Files.readString(settingsPath));
		} catch (IOException | JSONException e) {
			throw new IllegalStateException("Failed to read settings: " + settingsPath, e);
		}
		change.accept(settings);
		writeAtomically(settingsPath, settings);
	}

	public static synchronized void save(JSONObject settings) {
		if (!settings.has("comfy_url") && settings.has("comfy_relay_host")) {
			settings.put("comfy_url", migrateLegacyComfyUrl(
					settings.optString("comfy_relay_host", DEFAULT_COMFY_URL)));
		}
		settings.remove("comfy_relay_host");
		String llmServerUrl = stripTrailingSlash(settings.optString("llm_server_url",
				settings.optString("ollama_host", DEFAULT_OLLAMA_HOST)));
		settings.put("llm_server_url", llmServerUrl);
		settings.put("ollama_host", llmServerUrl);
		writeAtomically(settingsFilePath(), settings);
	}

	private static void writeAtomically(Path settingsPath, JSONObject settings) {
		Path temporary = null;
		try {
			Path parent = settingsPath.getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			String content = settings.toString(4) + System.lineSeparator();
			temporary = Files.createTempFile(parent, "settings-", ".tmp");
			Files.writeString(temporary, content, StandardCharsets.UTF_8);
			try {
				Files.move(temporary, settingsPath, StandardCopyOption.ATOMIC_MOVE,
						StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException unsupported) {
				Files.move(temporary, settingsPath, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Exception e) {
			throw new IllegalStateException("Failed to write settings: " + settingsPath, e);
		} finally {
			if (temporary != null) {
				try {
					Files.deleteIfExists(temporary);
				} catch (Exception ignored) {
				}
			}
		}
	}

	public static synchronized Path applyBeforeGraphRun() {
		JSONObject settings = loadOrCreate();
		applyRuntimeSettings(settings);
		return settingsFilePath();
	}

	/**
	 * Atomically update the active settings, persist their normalized form, and
	 * apply runtime-facing values such as the Ollama and ComfyUI URLs immediately.
	 */
	public static synchronized JSONObject updateAndApply(UnaryOperator<JSONObject> update) {
		if (update == null) {
			throw new IllegalArgumentException("Settings update is required");
		}
		JSONObject updated = update.apply(copy(loadOrCreate()));
		if (updated == null) {
			throw new IllegalArgumentException("Settings update returned null");
		}
		return saveAndApply(updated);
	}

	/** Replace the active settings and apply the resulting runtime configuration. */
	public static synchronized JSONObject saveAndApply(JSONObject settings) {
		if (settings == null) {
			throw new IllegalArgumentException("Settings are required");
		}
		save(copy(settings));
		JSONObject normalized = loadOrCreate();
		applyRuntimeSettings(normalized);
		return copy(normalized);
	}

	/**
	 * Reload the Ollama URL from the active application's {@code settings.json},
	 * apply it to the runtime, and return the normalized base URL. This is useful
	 * for callers such as model discovery that can run without executing a graph
	 * first.
	 */
	public static synchronized String applyConfiguredOllamaUrl() {
		return applyOllamaSettings(loadOrCreate());
	}

	public static Path settingsFilePath() {
		return userDirectoryPath().resolve("settings.json");
	}

	/** The host application's user data folder, alongside settings.json and data. */
	public static Path userDirectoryPath() {
		AppDirs.initIfAbsent(NeuDistribution.NAME);
		return AppDirs.root().toPath().toAbsolutePath().normalize();
	}

	private static JSONObject defaultSettings() {
		return new JSONObject()
				.put("comfy_url", DEFAULT_COMFY_URL)
				.put("llm_server_url", DEFAULT_OLLAMA_HOST)
				.put("ollama_host", DEFAULT_OLLAMA_HOST);
	}

	private static JSONObject copy(JSONObject settings) {
		return new JSONObject(settings.toString());
	}

	private static void applyRuntimeSettings(JSONObject settings) {
		applyComfySettings(settings);
		applyOllamaSettings(settings);
		applyComfyDirectory(settings);
		Env.reload();
	}

	private static void applyComfySettings(JSONObject settings) {
		String comfyUrl = settings.optString("comfy_url", "").trim();
		if (comfyUrl.isEmpty() && settings.has("comfy_port")) {
			comfyUrl = "http://localhost:" + settings.optInt("comfy_port", DEFAULT_COMFY_PORT);
		}
		if (!comfyUrl.isEmpty()) {
			comfyUrl = stripTrailingSlash(comfyUrl);
			LoomComfyUI.COMFY_URL = comfyUrl;
			LoomComfyUI.clearObjectInfoCache();
			System.setProperty("COMFY_URL", comfyUrl);
			System.setProperty("comfy_url", comfyUrl);
		}
		if (settings.has("comfy_port")) {
			String port = String.valueOf(settings.optInt("comfy_port", DEFAULT_COMFY_PORT));
			System.setProperty("COMFY_PORT", port);
			System.setProperty("comfy_port", port);
		}
	}

	private static String applyOllamaSettings(JSONObject settings) {
		String ollamaUrl = settings.optString("llm_server_url",
				settings.optString("ollama_host", DEFAULT_OLLAMA_HOST)).trim();
		if (ollamaUrl.isEmpty()) {
			ollamaUrl = DEFAULT_OLLAMA_HOST;
		}
		ollamaUrl = stripTrailingSlash(ollamaUrl);
		OllamaUtility.HOST_URL = ollamaUrl;
		Constants.OLLAMA_URL = ollamaUrl + "/";
		System.setProperty("LLM_SERVER_URL", ollamaUrl);
		System.setProperty("llm_server_url", ollamaUrl);
		System.setProperty("OLLAMA_HOST", ollamaUrl);
		System.setProperty("OLLAMA_URL", ollamaUrl);
		System.setProperty("ollama_host", ollamaUrl);
		return ollamaUrl;
	}

	private static void applyComfyDirectory(JSONObject settings) {
		String comfyDir = settings.optString("comfy_dir", "").trim();
		if (!comfyDir.isEmpty()) {
			System.setProperty("COMFYUI_DIR", comfyDir);
			System.setProperty("comfy_dir", comfyDir);
		}
	}

	private static String stripTrailingSlash(String value) {
		while (value.endsWith("/") && value.length() > "http://x".length()) {
			value = value.substring(0, value.length() - 1);
		}
		return value;
	}

	private static String migrateLegacyComfyUrl(String value) {
		String legacy = stripTrailingSlash(value == null ? "" : value.trim());
		if ("http://localhost:8443".equalsIgnoreCase(legacy)
				|| "http://127.0.0.1:8443".equalsIgnoreCase(legacy)) {
			return DEFAULT_COMFY_URL;
		}
		return legacy.isEmpty() ? DEFAULT_COMFY_URL : legacy;
	}
}
