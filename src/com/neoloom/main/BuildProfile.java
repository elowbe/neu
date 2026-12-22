package com.neoloom.main;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.EnumSet;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.main.NativeBuildService.BuildRequest;
import com.neoloom.main.NativeBuildService.BuildTarget;

/** Complete build-window state stored in the owning .neu document. */
public final class BuildProfile {
	public static final String DOCUMENT_KEY = "_neu";
	private static final String BUILD_KEY = "build";
	private static final int SCHEMA_VERSION = 1;

	private final String appName;
	private final String iconPath;
	private final EnumSet<BuildTarget> targets;
	private final boolean targetsConfigured;
	private final BuildSettings settings;
	private final ModelBuildOptions models;

	public ModelBuildOptions models() { return models; }

	public BuildProfile(String appName, String iconPath, EnumSet<BuildTarget> targets, boolean targetsConfigured,
			BuildSettings settings) {
		this(appName, iconPath, targets, targetsConfigured, settings, ModelBuildOptions.DEFAULT);
	}

	public BuildProfile(String appName, String iconPath, EnumSet<BuildTarget> targets, boolean targetsConfigured,
			BuildSettings settings, ModelBuildOptions models) {
		this.models = models;
		this.appName = appName == null ? "" : appName.trim();
		this.iconPath = iconPath == null ? "" : iconPath.trim();
		this.targets = targets == null || targets.isEmpty() ? EnumSet.noneOf(BuildTarget.class)
				: EnumSet.copyOf(targets);
		this.targetsConfigured = targetsConfigured;
		this.settings = settings == null ? BuildSettings.defaults() : settings.copy();
	}

	public static BuildProfile defaults() {
		return new BuildProfile("", "", EnumSet.noneOf(BuildTarget.class), false, BuildSettings.defaults());
	}

	public static BuildProfile fromDocument(JSONObject document) {
		if (document == null) {
			return defaults();
		}
		JSONObject neu = document.optJSONObject(DOCUMENT_KEY);
		return fromJSON(neu == null ? null : neu.optJSONObject(BUILD_KEY));
	}

	public static BuildProfile fromJSON(JSONObject build) {
		if (build == null) {
			return defaults();
		}
		EnumSet<BuildTarget> targets = EnumSet.noneOf(BuildTarget.class);
		JSONArray storedTargets = build.optJSONArray("targets");
		if (storedTargets != null) {
			for (int i = 0; i < storedTargets.length(); i++) {
				try {
					targets.add(BuildTarget.valueOf(storedTargets.getString(i)));
				} catch (Exception ignored) {
					// A newer Neu may have written a target this version does not know.
				}
			}
		}
		return new BuildProfile(build.optString("app_name", ""), build.optString("icon_path", ""), targets,
				storedTargets != null, BuildSettings.fromJSON(build.optJSONObject("packaging")),
				ModelBuildOptions.fromJSON(build.optJSONObject("models")));
	}

	public JSONObject toJSON() {
		JSONObject build = new JSONObject();
		build.put("schema", SCHEMA_VERSION);
		build.put("app_name", appName);
		build.put("icon_path", iconPath);
		if (targetsConfigured) {
			JSONArray storedTargets = new JSONArray();
			for (BuildTarget target : targets) {
				storedTargets.put(target.name());
			}
			build.put("targets", storedTargets);
		}
		build.put("packaging", settings.toJSON());
		build.put("models", models.toJSON());
		return build;
	}

	public void writeToDocument(JSONObject document) {
		JSONObject neu = document.optJSONObject(DOCUMENT_KEY);
		if (neu == null) {
			neu = new JSONObject();
			document.put(DOCUMENT_KEY, neu);
		}
		neu.put(BUILD_KEY, toJSON());
	}

	public BuildProfile withSettings(BuildSettings newSettings) {
		return new BuildProfile(appName, iconPath, targets, targetsConfigured, newSettings, models);
	}

	public BuildRequest toBuildRequest(String fallbackName) {
		Path icon = null;
		if (!iconPath.isBlank()) {
			try {
				icon = Path.of(iconPath);
			} catch (InvalidPathException error) {
				throw new IllegalArgumentException("The saved application icon path is invalid.", error);
			}
		}
		return new BuildRequest(resolvedAppName(fallbackName), icon, targets(), settings);
	}

	public String resolvedAppName(String fallbackName) {
		if (!appName.isBlank()) {
			return appName;
		}
		String fallback = fallbackName == null ? "" : fallbackName.trim();
		return fallback.isBlank() ? "untitled" : fallback;
	}

	public BuildProfile copy() {
		return new BuildProfile(appName, iconPath, targets, targetsConfigured, settings, models);
	}

	public long fingerprint() {
		long hash = 0xcbf29ce484222325L;
		StringBuilder state = new StringBuilder();
		state.append(models).append(appName).append('\0').append(iconPath).append('\0').append(targetsConfigured).append('\0');
		for (BuildTarget target : BuildTarget.values()) {
			state.append(targets.contains(target)).append('\0');
		}
		BuildSettings metadata = settings;
		state.append(metadata.appVersion()).append('\0').append(metadata.identifier()).append('\0')
				.append(metadata.vendor()).append('\0').append(metadata.description()).append('\0')
				.append(metadata.javaOptions()).append('\0').append(metadata.windowsUpgradeUuid()).append('\0')
				.append(metadata.windowsConsole()).append('\0').append(metadata.windowsPerUser());
		for (int i = 0; i < state.length(); i++) {
			hash ^= state.charAt(i);
			hash *= 0x100000001b3L;
		}
		return hash;
	}

	public String appName() {
		return appName;
	}

	public String iconPath() {
		return iconPath;
	}

	public EnumSet<BuildTarget> targets() {
		return targets.isEmpty() ? EnumSet.noneOf(BuildTarget.class) : EnumSet.copyOf(targets);
	}

	public boolean targetsConfigured() {
		return targetsConfigured;
	}

	public BuildSettings settings() {
		return settings.copy();
	}
}
