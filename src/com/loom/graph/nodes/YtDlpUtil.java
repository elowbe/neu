package com.loom.graph.nodes;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.jinteractive.main.Env;

final class YtDlpUtil {
	private static final String EXECUTABLE_NAME = isWindows() ? "yt-dlp.exe" : "yt-dlp";
	private static final String[] COMMON_DIRECTORIES = new String[] {
			"/opt/homebrew/bin",
			"/usr/local/bin",
			"/usr/bin",
			"/bin"
	};

	private YtDlpUtil() {
	}

	static String resolveExecutable() {
		String configuredPath = firstNonBlank(
				System.getProperty("yt-dlp.path"),
				System.getProperty("ytdlp.path"),
				Env.get("YT_DLP_PATH"),
				System.getenv("YT_DLP_PATH"));
		if (isValidExecutable(configuredPath)) {
			return configuredPath;
		}

		String pathEnv = firstNonBlank(Env.get("PATH"), System.getenv("PATH"));
		if (pathEnv != null) {
			for (String dir : pathEnv.split(File.pathSeparator)) {
				String candidate = Path.of(dir, EXECUTABLE_NAME).toString();
				if (isValidExecutable(candidate)) {
					return candidate;
				}
			}
		}

		for (String dir : COMMON_DIRECTORIES) {
			String candidate = Path.of(dir, EXECUTABLE_NAME).toString();
			if (isValidExecutable(candidate)) {
				return candidate;
			}
		}

		String userHome = System.getProperty("user.home");
		if (userHome != null && !userHome.isBlank()) {
			String localBin = Path.of(userHome, ".local", "bin", EXECUTABLE_NAME).toString();
			if (isValidExecutable(localBin)) {
				return localBin;
			}

			String pythonBin = findMacUserPythonExecutable(userHome);
			if (pythonBin != null) {
				return pythonBin;
			}
		}

		return "yt-dlp";
	}

	static void setupEnvironment(ProcessBuilder processBuilder) {
		Map<String, String> env = processBuilder.environment();
		env.putAll(Env.all());

		String currentPath = env.get("PATH");
		String pathWithCommonDirs = appendMissingPathDirs(currentPath);
		if (pathWithCommonDirs != null) {
			env.put("PATH", pathWithCommonDirs);
		}
	}

	private static String findMacUserPythonExecutable(String userHome) {
		File pythonRoot = Path.of(userHome, "Library", "Python").toFile();
		File[] versions = pythonRoot.listFiles(File::isDirectory);
		if (versions == null) {
			return null;
		}

		for (File version : versions) {
			String candidate = Path.of(version.getAbsolutePath(), "bin", EXECUTABLE_NAME).toString();
			if (isValidExecutable(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	private static String appendMissingPathDirs(String path) {
		String result = path;
		for (String dir : COMMON_DIRECTORIES) {
			if (!new File(dir).isDirectory()) {
				continue;
			}
			if (result == null || result.isBlank()) {
				result = dir;
			} else if (!containsPathDir(result, dir)) {
				result = result + File.pathSeparator + dir;
			}
		}
		return result;
	}

	private static boolean containsPathDir(String path, String dir) {
		for (String pathDir : path.split(File.pathSeparator)) {
			if (pathDir.equals(dir)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isValidExecutable(String path) {
		if (path == null || path.isBlank()) {
			return false;
		}

		File file = new File(path);
		if (path.contains(File.separator) && (!file.exists() || !file.canExecute())) {
			return false;
		}

		try {
			Process process = new ProcessBuilder(path, "--version").redirectErrorStream(true).start();
			boolean completed = process.waitFor(5, TimeUnit.SECONDS);
			if (!completed) {
				process.destroyForcibly();
				return false;
			}
			return process.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}

	private static String firstNonBlank(String... values) {
		for (String value : values) {
			if (value != null && !value.isBlank()) {
				return value.trim();
			}
		}
		return null;
	}

	private static boolean isWindows() {
		return System.getProperty("os.name").toLowerCase().contains("win");
	}
}
