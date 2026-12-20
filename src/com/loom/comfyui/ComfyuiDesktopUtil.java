package com.loom.comfyui;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;

public final class ComfyuiDesktopUtil {
	public static final String DEFAULT_WINDOWS_INSTALLER_URL = "https://download.comfy.org/windows/nsis/x64";

	private static final Pattern GITHUB_URL_PATTERN = Pattern.compile(
			"(?:https://github\\.com/|git@github\\.com:)([^/]+)/([^/]+?)(?:\\.git)?/?$");

	private ComfyuiDesktopUtil() {
	}

	public interface ProgressListener {
		void onProgress(long downloadedBytes, long totalBytes);
	}

	public static final class CommandResult {
		public int exitCode;
		public boolean timedOut;
		public String stdout;
		public String stderr;
	}

	public static final class InstallInfo {
		public File installDirectory;
		public File customNodesDirectory;
		public File modelsDirectory;
		public File pythonExecutable;
		public File desktopExecutable;
		public File configFile;
		public String detectionSource;
	}

	public static String parseRepositoryName(String githubUrl) {
		if (githubUrl == null) {
			return null;
		}
		Matcher matcher = GITHUB_URL_PATTERN.matcher(githubUrl.trim());
		if (!matcher.find()) {
			return null;
		}
		return matcher.group(2);
	}

	public static InstallInfo detectInstall() {
		return detectInstall(null);
	}

	public static InstallInfo detectInstall(File preferredCandidate) {
		List<CandidatePath> candidates = new ArrayList<>();
		addCandidate(candidates, "preferred", preferredCandidate);
		addCandidate(candidates, "COMFYUI_DIR", toFile(Env.get("COMFYUI_DIR")));

		File configFile = getDesktopConfigFile();
		if (configFile.exists()) {
			addCandidate(candidates, "desktop-config", configFile);
			for (File configCandidate : readCandidatePathsFromConfig(configFile)) {
				addCandidate(candidates, "desktop-config-value", configCandidate);
			}
		}

		String userHome = System.getProperty("user.home");
		if (userHome != null && !userHome.isBlank()) {
			addCandidate(candidates, "user-home", new File(userHome, "ComfyUI"));
		}

		File desktopExecutable = detectDesktopExecutable();
		if (desktopExecutable != null) {
			addCandidate(candidates, "desktop-executable", desktopExecutable.getParentFile());
		}

		for (CandidatePath candidate : candidates) {
			File installDirectory = normalizeInstallDirectory(candidate.file);
			if (installDirectory != null) {
				InstallInfo info = buildInstallInfo(installDirectory, configFile, candidate.source);
				if (info != null) {
					return info;
				}
			}
		}

		return null;
	}

	public static InstallInfo waitForInstall(long timeoutSeconds, long pollMillis, File preferredCandidate) {
		long deadline = System.currentTimeMillis() + Math.max(1L, timeoutSeconds) * 1000L;
		while (System.currentTimeMillis() <= deadline) {
			InstallInfo info = detectInstall(preferredCandidate);
			if (info != null) {
				return info;
			}
			try {
				Thread.sleep(Math.max(250L, pollMillis));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		return detectInstall(preferredCandidate);
	}

	public static File normalizeInstallDirectory(File candidate) {
		if (candidate == null) {
			return null;
		}

		LinkedHashSet<File> expanded = new LinkedHashSet<>();
		File absolute = candidate.getAbsoluteFile();
		expanded.add(absolute);

		if (absolute.isFile()) {
			File parent = absolute.getParentFile();
			if (parent != null) {
				expanded.add(parent);
			}
		}

		String name = absolute.getName();
		if ("models".equalsIgnoreCase(name) || "custom_nodes".equalsIgnoreCase(name) || ".venv".equalsIgnoreCase(name)) {
			File parent = absolute.getParentFile();
			if (parent != null) {
				expanded.add(parent);
			}
		}

		List<File> variations = new ArrayList<>(expanded);
		for (File file : variations) {
			expanded.add(new File(file, "ComfyUI"));
			File parent = file.getParentFile();
			if (parent != null && "ComfyUI".equalsIgnoreCase(file.getName())) {
				expanded.add(parent);
			}
		}

		for (File option : expanded) {
			if (isInstallDirectory(option)) {
				return option.getAbsoluteFile();
			}
		}

		return null;
	}

	public static File resolvePythonExecutable(File installDirectory) {
		if (installDirectory == null) {
			return null;
		}

		List<File> candidates = new ArrayList<>();
		candidates.add(new File(installDirectory, ".venv/Scripts/python.exe"));
		candidates.add(new File(installDirectory, ".venv/bin/python"));
		candidates.add(new File(installDirectory, "venv/Scripts/python.exe"));
		candidates.add(new File(installDirectory, "venv/bin/python"));

		File parent = installDirectory.getParentFile();
		if (parent != null) {
			candidates.add(new File(parent, ".venv/Scripts/python.exe"));
			candidates.add(new File(parent, ".venv/bin/python"));
		}

		for (File candidate : candidates) {
			if (candidate.exists() && candidate.isFile()) {
				return candidate.getAbsoluteFile();
			}
		}

		return null;
	}

	public static File detectDesktopExecutable() {
		String localAppData = System.getenv("LOCALAPPDATA");
		if (localAppData == null || localAppData.isBlank()) {
			return null;
		}

		List<File> candidates = new ArrayList<>();
		candidates.add(new File(localAppData, "Programs/comfyorgcomfyui-electron/ComfyUI.exe"));
		candidates.add(new File(localAppData, "Programs/ComfyUI/ComfyUI.exe"));
		candidates.add(new File(localAppData, "Programs/ComfyUI Desktop/ComfyUI.exe"));

		for (File candidate : candidates) {
			if (candidate.exists() && candidate.isFile()) {
				return candidate.getAbsoluteFile();
			}
		}

		File programsDir = new File(localAppData, "Programs");
		if (programsDir.exists() && programsDir.isDirectory()) {
			File[] children = programsDir.listFiles();
			if (children != null) {
				for (File child : children) {
					String childName = child.getName().toLowerCase();
					if (!child.isDirectory() || childName.contains("comfy") == false) {
						continue;
					}
					File[] executables = child.listFiles((dir, fileName) -> fileName.toLowerCase().endsWith(".exe"));
					if (executables == null) {
						continue;
					}
					for (File executable : executables) {
						if (executable.getName().toLowerCase().contains("comfy")) {
							return executable.getAbsoluteFile();
						}
					}
				}
			}
		}

		return null;
	}

	public static void downloadFile(String url, File outputFile, ProgressListener progressListener) throws Exception {
		if (outputFile == null) {
			throw new IllegalArgumentException("Output file is required");
		}

		File parent = outputFile.getParentFile();
		if (parent != null && parent.exists() == false) {
			parent.mkdirs();
		}

		java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
		connection.setRequestProperty("User-Agent", "Loom-ComfyUI-Installer/1.0");
		connection.setInstanceFollowRedirects(true);

		int responseCode = connection.getResponseCode();
		if (responseCode < 200 || responseCode >= 300) {
			throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage());
		}

		long totalBytes = connection.getContentLengthLong();
		long downloadedBytes = 0L;
		long lastUpdate = 0L;

		try (InputStream inputStream = connection.getInputStream();
				FileOutputStream outputStream = new FileOutputStream(outputFile)) {
			byte[] buffer = new byte[8192];
			int bytesRead;
			while ((bytesRead = inputStream.read(buffer)) != -1) {
				outputStream.write(buffer, 0, bytesRead);
				downloadedBytes += bytesRead;

				long now = System.currentTimeMillis();
				if (progressListener != null && (now - lastUpdate > 300 || totalBytes > 0 && downloadedBytes == totalBytes)) {
					progressListener.onProgress(downloadedBytes, totalBytes);
					lastUpdate = now;
				}
			}
		}

		if (progressListener != null) {
			progressListener.onProgress(downloadedBytes, totalBytes);
		}
	}

	public static Process startDetached(List<String> command, File workingDirectory) throws IOException {
		ProcessBuilder processBuilder = new ProcessBuilder(command);
		if (workingDirectory != null && workingDirectory.exists()) {
			processBuilder.directory(workingDirectory);
		}
		processBuilder.environment().putAll(Env.all());
		return processBuilder.start();
	}

	public static CommandResult executeCommand(List<String> command, File workingDirectory, long timeoutSeconds,
			boolean redirectErrorStream, Consumer<String> stdoutListener, Consumer<String> stderrListener)
			throws IOException, InterruptedException {
		ProcessBuilder processBuilder = new ProcessBuilder(command);
		processBuilder.redirectErrorStream(redirectErrorStream);
		if (workingDirectory != null && workingDirectory.exists()) {
			processBuilder.directory(workingDirectory);
		}
		processBuilder.environment().putAll(Env.all());

		Process process = processBuilder.start();

		StringBuilder stdout = new StringBuilder();
		StringBuilder stderr = new StringBuilder();

		Thread stdoutThread = new Thread(() -> readStream(process.getInputStream(), stdout, stdoutListener));
		Thread stderrThread = redirectErrorStream ? null
				: new Thread(() -> readStream(process.getErrorStream(), stderr, stderrListener));

		stdoutThread.start();
		if (stderrThread != null) {
			stderrThread.start();
		}

		boolean finished = process.waitFor(Math.max(1L, timeoutSeconds), TimeUnit.SECONDS);

		CommandResult result = new CommandResult();
		result.timedOut = finished == false;

		if (finished == false) {
			killProcessTree(process);
			result.exitCode = -1;
		} else {
			result.exitCode = process.exitValue();
		}

		try {
			stdoutThread.join(1000);
			if (stderrThread != null) {
				stderrThread.join(1000);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}

		result.stdout = stdout.toString();
		result.stderr = redirectErrorStream ? "" : stderr.toString();
		return result;
	}

	private static InstallInfo buildInstallInfo(File installDirectory, File configFile, String detectionSource) {
		if (installDirectory == null) {
			return null;
		}

		File customNodesDirectory = new File(installDirectory, "custom_nodes");
		File modelsDirectory = new File(installDirectory, "models");
		if (customNodesDirectory.isDirectory() == false || modelsDirectory.isDirectory() == false) {
			return null;
		}

		InstallInfo info = new InstallInfo();
		info.installDirectory = installDirectory.getAbsoluteFile();
		info.customNodesDirectory = customNodesDirectory.getAbsoluteFile();
		info.modelsDirectory = modelsDirectory.getAbsoluteFile();
		info.pythonExecutable = resolvePythonExecutable(installDirectory);
		info.desktopExecutable = detectDesktopExecutable();
		info.configFile = configFile != null && configFile.exists() ? configFile.getAbsoluteFile() : null;
		info.detectionSource = detectionSource;
		return info;
	}

	private static boolean isInstallDirectory(File directory) {
		if (directory == null || directory.exists() == false || directory.isDirectory() == false) {
			return false;
		}
		return new File(directory, "models").isDirectory() && new File(directory, "custom_nodes").isDirectory();
	}

	private static File getDesktopConfigFile() {
		String appData = System.getenv("APPDATA");
		if (appData == null || appData.isBlank()) {
			return new File("config.json");
		}
		return new File(appData, "ComfyUI/config.json");
	}

	private static List<File> readCandidatePathsFromConfig(File configFile) {
		List<File> results = new ArrayList<>();
		if (configFile == null || configFile.exists() == false || configFile.isFile() == false) {
			return results;
		}

		try {
			String content = Files.readString(configFile.toPath(), StandardCharsets.UTF_8);
			JSONObject jsonObject = new JSONObject(content);
			collectCandidatePaths(jsonObject, results);
		} catch (Exception ignored) {
		}

		return results;
	}

	private static void collectCandidatePaths(Object value, List<File> results) {
		if (value instanceof JSONObject) {
			JSONObject object = (JSONObject) value;
			for (String key : object.keySet()) {
				collectCandidatePaths(object.get(key), results);
			}
			return;
		}

		if (value instanceof JSONArray) {
			JSONArray array = (JSONArray) value;
			for (int i = 0; i < array.length(); i++) {
				collectCandidatePaths(array.get(i), results);
			}
			return;
		}

		if (value instanceof String == false) {
			return;
		}

		String stringValue = Env.replaceEnvVars(((String) value).trim());
		if (stringValue.isEmpty() || stringValue.startsWith("http://") || stringValue.startsWith("https://")) {
			return;
		}

		if (stringValue.startsWith("~")) {
			stringValue = System.getProperty("user.home") + stringValue.substring(1);
		}

		if (looksLikePath(stringValue)) {
			results.add(new File(stringValue));
		}
	}

	private static boolean looksLikePath(String value) {
		return value.matches("^[A-Za-z]:.*") || value.startsWith("\\\\") || value.contains("\\") || value.startsWith("/");
	}

	private static void addCandidate(List<CandidatePath> candidates, String source, File file) {
		if (file == null) {
			return;
		}

		LinkedHashMap<String, CandidatePath> unique = new LinkedHashMap<>();
		for (CandidatePath candidate : candidates) {
			unique.put(candidate.file.getAbsolutePath(), candidate);
		}

		CandidatePath candidate = new CandidatePath(source, file.getAbsoluteFile());
		unique.putIfAbsent(candidate.file.getAbsolutePath(), candidate);

		candidates.clear();
		candidates.addAll(unique.values());
	}

	private static File toFile(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return new File(value.trim());
	}

	private static void readStream(InputStream stream, StringBuilder buffer, Consumer<String> listener) {
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				buffer.append(line).append("\n");
				if (listener != null) {
					listener.accept(line);
				}
			}
		} catch (IOException ignored) {
		}
	}

	private static void killProcessTree(Process process) {
		try {
			ProcessHandle handle = process.toHandle();
			handle.descendants().forEach(child -> {
				try {
					child.destroy();
				} catch (Exception ignored) {
				}
			});
			Thread.sleep(200);
			handle.descendants().forEach(child -> {
				try {
					if (child.isAlive()) {
						child.destroyForcibly();
					}
				} catch (Exception ignored) {
				}
			});
			if (handle.isAlive()) {
				handle.destroy();
				Thread.sleep(200);
			}
			if (handle.isAlive()) {
				handle.destroyForcibly();
			}
		} catch (Exception ignored) {
			try {
				process.destroyForcibly();
			} catch (Exception ignoredAgain) {
			}
		}
	}

	private static final class CandidatePath {
		private final String source;
		private final File file;

		private CandidatePath(String source, File file) {
			this.source = source;
			this.file = file;
		}
	}
}
