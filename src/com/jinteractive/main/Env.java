package com.jinteractive.main;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

/**
 * Values in the optional app data file {@code env} override OS environment
 * variables. JVM system properties are the final fallback.
 */
public final class Env {
	private static final String ENV_FILE_NAME = "env";

	private static final ConcurrentHashMap<String, String> fileEnv = new ConcurrentHashMap<>();
	private static volatile boolean initialized = false;
	private static volatile long lastLoadedModified = -1L;
	private static volatile long lastLoadedSize = -1L;
	private static volatile boolean lastLoadedExists = false;

	private Env() {
	}

	private static void ensureLoaded() {
		synchronized (Env.class) {
			if (!initialized) {
				reloadFromDisk();
				initialized = true;
				return;
			}
			refreshIfChanged();
		}
	}

	public static void reload() {
		synchronized (Env.class) {
			reloadFromDisk();
			initialized = true;
		}
	}

	private static File getEnvFile() {
		return appFile(ENV_FILE_NAME);
	}

	/**
	 * Resolve a file in the app data folder, falling back to the working directory
	 * for hosts that never called {@link AppDirs#init(String)}.
	 */
	private static File appFile(String name) {
		return AppDirs.isInitialized() ? AppDirs.path(name) : new File(name);
	}

	private static void reloadFromDisk() {
		File envFile = getEnvFile();
		fileEnv.clear();

		File settingsFile = appFile("settings.json");
		if (settingsFile.exists()) {
			JSONObject settingsObj = null;
			try {
				settingsObj = new JSONObject(FileUtil.readFileAsString(settingsFile.getAbsolutePath()));
				if (settingsObj.has("comfy_dir")) {
					fileEnv.put("COMFYUI_DIR", settingsObj.getString("comfy_dir"));
				}
			} catch (Exception e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}

		}

		boolean exists = envFile.exists() && envFile.isFile();
		if (exists) {
			Properties props = new Properties();
			try (FileInputStream fis = new FileInputStream(envFile)) {
				props.load(fis);
				for (String name : props.stringPropertyNames()) {
					String value = props.getProperty(name);
					if (value != null) {
						fileEnv.put(name, value);
					}
				}
			} catch (IOException ignored) {
				// Keep fileEnv as-is if load fails
			}
		}
		lastLoadedExists = exists;
		lastLoadedModified = exists ? envFile.lastModified() : -1L;
		lastLoadedSize = exists ? envFile.length() : -1L;
	}

	private static void refreshIfChanged() {
		File envFile = getEnvFile();
		boolean exists = envFile.exists() && envFile.isFile();
		long mod = exists ? envFile.lastModified() : -1L;
		long size = exists ? envFile.length() : -1L;
		if (exists != lastLoadedExists || mod != lastLoadedModified || size != lastLoadedSize) {
			reloadFromDisk();
		}
	}

	/**
	 * Get an environment value. Looks in env.properties first, then OS environment,
	 * then Java system properties.
	 */
	public static String get(String key) {
		ensureLoaded();
		String v = fileEnv.get(key);
		if (v != null)
			return v;
		v = System.getenv(key);
		if (v != null)
			return v;
		return System.getProperty(key);
	}

	/**
	 * Get a merged, immutable map of environment variables where env.properties
	 * entries take precedence over OS environment.
	 */
	public static Map<String, String> all() {
		ensureLoaded();
		Map<String, String> merged = new HashMap<>(System.getenv());
		merged.putAll(fileEnv);
		return Collections.unmodifiableMap(merged);
	}

	private static final Pattern CURLY_PATTERN = Pattern.compile("\\$\\{([^}]+)}");
	private static final Pattern DOLLAR_PATTERN = Pattern.compile("\\$([a-zA-Z_][a-zA-Z0-9_]*)");

	/**
	 * Replace ${VAR} and $VAR patterns in the input string using merged env.
	 */
	public static String replaceEnvVars(String input) {
		if (input == null || input.isEmpty())
			return input;
		ensureLoaded();

		String result = input;

		Matcher m1 = CURLY_PATTERN.matcher(result);
		StringBuffer sb1 = new StringBuffer();
		while (m1.find()) {
			String var = m1.group(1);
			String value = get(var);
			m1.appendReplacement(sb1, Matcher.quoteReplacement(value != null ? value : ""));
		}
		m1.appendTail(sb1);
		result = sb1.toString();

		Matcher m2 = DOLLAR_PATTERN.matcher(result);
		StringBuffer sb2 = new StringBuffer();
		while (m2.find()) {
			String var = m2.group(1);
			String value = get(var);
			m2.appendReplacement(sb2, Matcher.quoteReplacement(value != null ? value : ""));
		}
		m2.appendTail(sb2);
		return sb2.toString();
	}
}
