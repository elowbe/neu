package com.loom.graph.nodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Resolves common per-user directories using each operating system's conventions. */
final class CommonDirectoryResolver {
	private CommonDirectoryResolver() {
	}

	static Path resolve(CommonDirectoryType type) {
		String osName = System.getProperty("os.name", "");
		String userHome = System.getProperty("user.home", ".");
		Map<String, String> environment = System.getenv();
		String userDirectories = readXdgUserDirectories(osName, userHome, environment);
		return resolve(type, osName, userHome, environment, userDirectories);
	}

	static Path resolve(CommonDirectoryType type, String osName, String userHome,
			Map<String, String> environment, String xdgUserDirectories) {
		if (type == null) {
			throw new IllegalArgumentException("Directory type is required");
		}
		Map<String, String> env = environment == null ? Collections.emptyMap() : environment;
		String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		Path home = homeDirectory(os, userHome, env);

		if (type == CommonDirectoryType.HOME) {
			return normalize(home);
		}
		if (type == CommonDirectoryType.TEMPORARY) {
			return environmentPath(env, "TMPDIR", systemTemporaryDirectory());
		}

		if (os.contains("win")) {
			return resolveWindows(type, home, env);
		}
		if (os.contains("mac") || os.contains("darwin")) {
			return resolveMac(type, home);
		}
		return resolveUnix(type, home, env, parseXdgUserDirectories(xdgUserDirectories, home));
	}

	private static Path resolveWindows(CommonDirectoryType type, Path home, Map<String, String> env) {
		Path roamingAppData = environmentPath(env, "APPDATA", home.resolve("AppData").resolve("Roaming"));
		Path localAppData = environmentPath(env, "LOCALAPPDATA", home.resolve("AppData").resolve("Local"));
		return normalize(switch (type) {
		case DESKTOP -> preferredWindowsUserFolder(home, env, "Desktop");
		case DOCUMENTS -> preferredWindowsUserFolder(home, env, "Documents");
		case DOWNLOADS -> preferredWindowsUserFolder(home, env, "Downloads");
		case MUSIC -> preferredWindowsUserFolder(home, env, "Music");
		case PICTURES -> preferredWindowsUserFolder(home, env, "Pictures");
		case VIDEOS -> preferredWindowsUserFolder(home, env, "Videos");
		case PUBLIC -> environmentPath(env, "PUBLIC", home.resolve("Public"));
		case APPLICATION_DATA, CONFIGURATION -> roamingAppData;
		case LOCAL_APPLICATION_DATA, CACHE, STATE, LOGS -> localAppData;
		default -> home;
		});
	}

	private static Path resolveMac(CommonDirectoryType type, Path home) {
		Path library = home.resolve("Library");
		return normalize(switch (type) {
		case DESKTOP -> home.resolve("Desktop");
		case DOCUMENTS -> home.resolve("Documents");
		case DOWNLOADS -> home.resolve("Downloads");
		case MUSIC -> home.resolve("Music");
		case PICTURES -> home.resolve("Pictures");
		case VIDEOS -> home.resolve("Movies");
		case PUBLIC -> home.resolve("Public");
		case APPLICATION_DATA, LOCAL_APPLICATION_DATA, STATE -> library.resolve("Application Support");
		case CONFIGURATION -> library.resolve("Preferences");
		case CACHE -> library.resolve("Caches");
		case LOGS -> library.resolve("Logs");
		default -> home;
		});
	}

	private static Path resolveUnix(CommonDirectoryType type, Path home, Map<String, String> env,
			Map<String, Path> userDirectories) {
		Path data = xdgHome(env, "XDG_DATA_HOME", home.resolve(".local").resolve("share"));
		Path config = xdgHome(env, "XDG_CONFIG_HOME", home.resolve(".config"));
		Path cache = xdgHome(env, "XDG_CACHE_HOME", home.resolve(".cache"));
		Path state = xdgHome(env, "XDG_STATE_HOME", home.resolve(".local").resolve("state"));
		return normalize(switch (type) {
		case DESKTOP -> userDirectories.getOrDefault("DESKTOP", home.resolve("Desktop"));
		case DOCUMENTS -> userDirectories.getOrDefault("DOCUMENTS", home.resolve("Documents"));
		case DOWNLOADS -> userDirectories.getOrDefault("DOWNLOAD", home.resolve("Downloads"));
		case MUSIC -> userDirectories.getOrDefault("MUSIC", home.resolve("Music"));
		case PICTURES -> userDirectories.getOrDefault("PICTURES", home.resolve("Pictures"));
		case VIDEOS -> userDirectories.getOrDefault("VIDEOS", home.resolve("Videos"));
		case PUBLIC -> userDirectories.getOrDefault("PUBLICSHARE", home.resolve("Public"));
		case APPLICATION_DATA, LOCAL_APPLICATION_DATA -> data;
		case CONFIGURATION -> config;
		case CACHE -> cache;
		case STATE, LOGS -> state;
		default -> home;
		});
	}

	private static Path preferredWindowsUserFolder(Path home, Map<String, String> env, String folderName) {
		Path oneDrive = pathOrNull(env.get("OneDrive"));
		if (oneDrive == null) {
			oneDrive = pathOrNull(env.get("OneDriveConsumer"));
		}
		if (oneDrive != null) {
			Path redirected = oneDrive.resolve(folderName);
			if (Files.isDirectory(redirected)) {
				return redirected;
			}
		}
		return home.resolve(folderName);
	}

	private static Path homeDirectory(String os, String userHome, Map<String, String> env) {
		Path fallback = pathOrNull(userHome);
		if (fallback == null) {
			fallback = Path.of(".");
		}
		if (os.contains("win")) {
			return environmentPath(env, "USERPROFILE", fallback);
		}
		return fallback;
	}

	private static Path systemTemporaryDirectory() {
		Path temporary = pathOrNull(System.getProperty("java.io.tmpdir"));
		return temporary == null ? Path.of(".") : temporary;
	}

	private static Path environmentPath(Map<String, String> env, String name, Path fallback) {
		Path configured = pathOrNull(env.get(name));
		return normalize(configured == null ? fallback : configured);
	}

	private static Path xdgHome(Map<String, String> env, String name, Path fallback) {
		Path configured = pathOrNull(env.get(name));
		return configured != null && configured.isAbsolute() ? normalize(configured) : normalize(fallback);
	}

	private static Path pathOrNull(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return Path.of(value.trim());
		} catch (InvalidPathException e) {
			return null;
		}
	}

	private static Path normalize(Path path) {
		return path.toAbsolutePath().normalize();
	}

	private static String readXdgUserDirectories(String osName, String userHome, Map<String, String> env) {
		String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		if (os.contains("win") || os.contains("mac") || os.contains("darwin")) {
			return null;
		}
		Path home = homeDirectory(os, userHome, env);
		Path config = xdgHome(env, "XDG_CONFIG_HOME", home.resolve(".config"));
		try {
			return Files.readString(config.resolve("user-dirs.dirs"));
		} catch (IOException | SecurityException e) {
			return null;
		}
	}

	private static Map<String, Path> parseXdgUserDirectories(String contents, Path home) {
		Map<String, Path> directories = new HashMap<>();
		if (contents == null || contents.isBlank()) {
			return directories;
		}
		for (String line : contents.split("\\R")) {
			String trimmed = line.trim();
			if (!trimmed.startsWith("XDG_") || !trimmed.contains("_DIR=")) {
				continue;
			}
			int separator = trimmed.indexOf("_DIR=");
			String key = trimmed.substring(4, separator);
			String value = trimmed.substring(separator + 5).trim();
			if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
				value = value.substring(1, value.length() - 1);
			}
			value = unescape(value).replace("${HOME}", home.toString()).replace("$HOME", home.toString());
			Path path = pathOrNull(value);
			if (path != null) {
				directories.put(key, normalize(path.isAbsolute() ? path : home.resolve(path)));
			}
		}
		return directories;
	}

	private static String unescape(String value) {
		StringBuilder result = new StringBuilder(value.length());
		boolean escaped = false;
		for (int i = 0; i < value.length(); i++) {
			char character = value.charAt(i);
			if (escaped) {
				result.append(character);
				escaped = false;
			} else if (character == '\\') {
				escaped = true;
			} else {
				result.append(character);
			}
		}
		if (escaped) {
			result.append('\\');
		}
		return result.toString();
	}
}

enum CommonDirectoryType {
	HOME,
	DESKTOP,
	DOCUMENTS,
	DOWNLOADS,
	MUSIC,
	PICTURES,
	VIDEOS,
	PUBLIC,
	APPLICATION_DATA,
	LOCAL_APPLICATION_DATA,
	CONFIGURATION,
	CACHE,
	STATE,
	LOGS,
	TEMPORARY
}
