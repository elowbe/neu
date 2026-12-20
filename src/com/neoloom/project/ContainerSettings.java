package com.neoloom.project;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.json.JSONObject;

/**
 * How a project is packaged as an OCI container image, stored under
 * {@code "container"} in {@code project.json}.
 */
public final class ContainerSettings {
	public static final String DEFAULT_BASE_IMAGE = "eclipse-temurin:21-jre";

	public enum Engine {
		AUTO, DOCKER, PODMAN;

		public static Engine parse(String value) {
			try {
				return valueOf(value == null ? "AUTO" : value.trim().toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException e) {
				return AUTO;
			}
		}
	}

	private String image;
	private String tag;
	private String baseImage;
	private String ports;
	private String env;
	private String platform;
	private Engine engine;
	private boolean saveArchive;

	public ContainerSettings(String image, String tag, String baseImage, String ports, String env, String platform,
			Engine engine, boolean saveArchive) {
		this.image = clean(image);
		this.tag = clean(tag);
		this.baseImage = clean(baseImage).isEmpty() ? DEFAULT_BASE_IMAGE : clean(baseImage);
		this.ports = clean(ports);
		this.env = env == null ? "" : env.trim();
		this.platform = clean(platform);
		this.engine = engine == null ? Engine.AUTO : engine;
		this.saveArchive = saveArchive;
	}

	public static ContainerSettings defaults() {
		return new ContainerSettings("", "", DEFAULT_BASE_IMAGE, "", "", "", Engine.AUTO, true);
	}

	public static ContainerSettings fromJSON(JSONObject json) {
		if (json == null) {
			return defaults();
		}
		return new ContainerSettings(json.optString("image", ""), json.optString("tag", ""),
				json.optString("base_image", DEFAULT_BASE_IMAGE), json.optString("ports", ""),
				json.optString("env", ""), json.optString("platform", ""), Engine.parse(json.optString("engine")),
				json.optBoolean("save_archive", true));
	}

	public JSONObject toJSON() {
		JSONObject json = new JSONObject();
		json.put("image", image);
		json.put("tag", tag);
		json.put("base_image", baseImage);
		json.put("ports", ports);
		json.put("env", env);
		json.put("platform", platform);
		json.put("engine", engine.name().toLowerCase(Locale.ROOT));
		json.put("save_archive", saveArchive);
		return json;
	}

	public ContainerSettings copy() {
		return new ContainerSettings(image, tag, baseImage, ports, env, platform, engine, saveArchive);
	}

	/** Problems a user can fix in settings, or null when the settings are usable. */
	public String validate() {
		if (!image.isEmpty() && !image.matches("[a-z0-9]+([._/-][a-z0-9]+)*(:[0-9]+)?([/][a-z0-9]+([._-][a-z0-9]+)*)*")) {
			return "Image name may contain only lowercase letters, digits, '.', '_', '-' and '/'.";
		}
		if (!tag.isEmpty() && !tag.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}")) {
			return "Image tag may contain letters, digits, '_', '.' and '-' (max 128).";
		}
		for (String port : portList()) {
			if (!port.matches("\\d{1,5}(/(tcp|udp))?")) {
				return "Ports must be numbers such as 8080 or 5000/udp, separated by commas.";
			}
		}
		for (String entry : envEntries().keySet()) {
			if (!entry.matches("[A-Za-z_][A-Za-z0-9_]*")) {
				return "Environment variable '" + entry + "' is not a valid name.";
			}
		}
		if (!platform.isEmpty() && !platform.matches("[a-z0-9]+/[a-z0-9]+(/[a-z0-9]+)?(,[a-z0-9]+/[a-z0-9]+(/[a-z0-9]+)?)*")) {
			return "Platform must look like linux/amd64 or linux/arm64.";
		}
		return null;
	}

	/** Image name to use: the configured one, or the project's slug. */
	public String resolvedImage(String fallback) {
		return image.isEmpty() ? fallback : image;
	}

	/** Tag to use: the configured one, or the app version. */
	public String resolvedTag(String fallback) {
		return tag.isEmpty() ? (fallback == null || fallback.isBlank() ? "latest" : fallback) : tag;
	}

	public List<String> portList() {
		List<String> list = new ArrayList<>();
		for (String part : ports.split("[,\\s]+")) {
			if (!part.isBlank()) {
				list.add(part.trim());
			}
		}
		return list;
	}

	/** {@code KEY=VALUE} pairs separated by commas or new lines. */
	public Map<String, String> envEntries() {
		Map<String, String> map = new LinkedHashMap<>();
		for (String part : env.split("[,\\n]+")) {
			String entry = part.trim();
			if (entry.isEmpty()) {
				continue;
			}
			int eq = entry.indexOf('=');
			if (eq < 0) {
				map.put(entry, "");
			} else {
				map.put(entry.substring(0, eq).trim(), entry.substring(eq + 1).trim());
			}
		}
		return map;
	}

	private static String clean(String value) {
		return value == null ? "" : value.trim();
	}

	public String image() {
		return image;
	}

	public String tag() {
		return tag;
	}

	public String baseImage() {
		return baseImage;
	}

	public String ports() {
		return ports;
	}

	public String env() {
		return env;
	}

	public String platform() {
		return platform;
	}

	public Engine engine() {
		return engine;
	}

	public boolean saveArchive() {
		return saveArchive;
	}
}
