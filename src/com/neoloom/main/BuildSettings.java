package com.neoloom.main;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.json.JSONObject;

import com.loom.NeuDistribution;

/**
 * Packaging metadata and platform switches stored in a graph's BuildProfile.
 */
public final class BuildSettings {
	public static final String DEFAULT_VERSION = "1.0.0";
	public static final String DEFAULT_IDENTIFIER = NeuDistribution.PACKAGE_PREFIX + ".app";

	private String appVersion;
	private String identifier;
	private String vendor;
	private String description;
	private String javaOptions;
	private String windowsUpgradeUuid;
	private boolean windowsConsole;
	private boolean windowsPerUser;

	public BuildSettings(String appVersion, String identifier, String vendor, String description, String javaOptions,
			String windowsUpgradeUuid, boolean windowsConsole, boolean windowsPerUser) {
		this.appVersion = normalized(appVersion, DEFAULT_VERSION);
		this.identifier = normalized(identifier, DEFAULT_IDENTIFIER);
		this.vendor = normalized(vendor, NeuDistribution.NAME);
		this.description = normalized(description, "Application built with Neu");
		this.javaOptions = javaOptions == null ? "" : javaOptions.trim();
		this.windowsUpgradeUuid = normalized(windowsUpgradeUuid, stableUpgradeUuid(this.identifier));
		this.windowsConsole = windowsConsole;
		this.windowsPerUser = windowsPerUser;
	}

	public static BuildSettings defaults() {
		return new BuildSettings(DEFAULT_VERSION, DEFAULT_IDENTIFIER, NeuDistribution.NAME, "Application built with Neu", "", "",
				false, true);
	}

	public static BuildSettings fromJSON(JSONObject build) {
		BuildSettings defaults = defaults();
		if (build == null) {
			return defaults;
		}
		String identifier = build.optString("identifier", defaults.identifier());
		return new BuildSettings(build.optString("app_version", defaults.appVersion()), identifier,
				build.optString("vendor", defaults.vendor()), build.optString("description", defaults.description()),
				build.optString("java_options", defaults.javaOptions()),
				build.optString("windows_upgrade_uuid", stableUpgradeUuid(identifier)),
				build.optBoolean("windows_console", defaults.windowsConsole()),
				build.optBoolean("windows_per_user", defaults.windowsPerUser()));
	}

	public JSONObject toJSON() {
		JSONObject build = new JSONObject();
		build.put("app_version", appVersion);
		build.put("identifier", identifier);
		build.put("vendor", vendor);
		build.put("description", description);
		build.put("java_options", javaOptions);
		build.put("windows_upgrade_uuid", windowsUpgradeUuid);
		build.put("windows_console", windowsConsole);
		build.put("windows_per_user", windowsPerUser);
		return build;
	}

	public String validate() {
		if (!appVersion.matches("[1-9][0-9]*\\.[0-9]+\\.[0-9]+")) {
			return "App version must use MAJOR.MINOR.PATCH and MAJOR must be at least 1.";
		}
		if (!identifier.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
			return "Package identifier may contain only letters, numbers, periods, underscores, and hyphens.";
		}
		try {
			UUID.fromString(windowsUpgradeUuid);
		} catch (Exception error) {
			return "Windows upgrade UUID must be a valid UUID.";
		}
		return null;
	}

	public BuildSettings copy() {
		return new BuildSettings(appVersion, identifier, vendor, description, javaOptions, windowsUpgradeUuid,
				windowsConsole, windowsPerUser);
	}

	public static String stableUpgradeUuid(String identifier) {
		return UUID.nameUUIDFromBytes(("neu-build:" + normalized(identifier, DEFAULT_IDENTIFIER))
				.getBytes(StandardCharsets.UTF_8)).toString();
	}

	private static String normalized(String value, String fallback) {
		String result = value == null ? "" : value.trim();
		return result.isEmpty() ? fallback : result;
	}

	public String appVersion() {
		return appVersion;
	}

	public void setAppVersion(String appVersion) {
		this.appVersion = appVersion == null ? "" : appVersion.trim();
	}

	public String identifier() {
		return identifier;
	}

	public void setIdentifier(String identifier) {
		this.identifier = identifier == null ? "" : identifier.trim();
	}

	public String vendor() {
		return vendor;
	}

	public void setVendor(String vendor) {
		this.vendor = vendor == null ? "" : vendor.trim();
	}

	public String description() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description == null ? "" : description.trim();
	}

	public String javaOptions() {
		return javaOptions;
	}

	public void setJavaOptions(String javaOptions) {
		this.javaOptions = javaOptions == null ? "" : javaOptions.trim();
	}

	public String windowsUpgradeUuid() {
		return windowsUpgradeUuid;
	}

	public void setWindowsUpgradeUuid(String windowsUpgradeUuid) {
		this.windowsUpgradeUuid = windowsUpgradeUuid == null ? "" : windowsUpgradeUuid.trim();
	}

	public boolean windowsConsole() {
		return windowsConsole;
	}

	public void setWindowsConsole(boolean windowsConsole) {
		this.windowsConsole = windowsConsole;
	}

	public boolean windowsPerUser() {
		return windowsPerUser;
	}

	public void setWindowsPerUser(boolean windowsPerUser) {
		this.windowsPerUser = windowsPerUser;
	}
}
