package com.neoloom.main;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

/** Host-gated native packaging for runnable graph JARs. */
public final class NativeBuildService {
	private static final String LINUX_DOCKER_IMAGE = "neu-linux-builder:21-bsdtar";
	private static final String REQUIRED_MODULES = "java.se,jdk.httpserver,jdk.management,jdk.unsupported,jdk.crypto.ec";
	private static final int MACH_O_64_MAGIC = 0xfeedfacf;
	private static final int MACH_O_LC_UUID = 0x1b;
	static final String MACOS_LOCAL_NETWORK_USAGE_DESCRIPTION =
			"This application connects to services such as ComfyUI and Ollama on your local network.";

	public enum HostPlatform {
		MACOS, WINDOWS, LINUX, OTHER;

		public static HostPlatform current() {
			return fromOsName(System.getProperty("os.name", ""));
		}

		static HostPlatform fromOsName(String osName) {
			String normalized = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
			if (normalized.contains("mac") || normalized.contains("darwin")) {
				return MACOS;
			}
			if (normalized.contains("win")) {
				return WINDOWS;
			}
			if (normalized.contains("linux")) {
				return LINUX;
			}
			return OTHER;
		}
	}

	public enum BuildTarget {
		JAR("Executable JAR (.jar)"), MACOS("macOS (.app + .dmg)"), WINDOWS("Windows (.exe + .msi)"),
		LINUX("Linux (.deb + portable app)"), CONTAINER("Container image (OCI / Docker)");

		private final String label;

		BuildTarget(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	public record TargetAvailability(boolean available, String detail) {
		public TargetAvailability {
			detail = detail == null ? "" : detail;
		}
	}

	public record Capabilities(HostPlatform host, Path jpackage, Map<BuildTarget, TargetAvailability> targets) {
		public Capabilities {
			EnumMap<BuildTarget, TargetAvailability> copy = new EnumMap<>(BuildTarget.class);
			if (targets != null) {
				copy.putAll(targets);
			}
			targets = Collections.unmodifiableMap(copy);
		}

		public TargetAvailability availability(BuildTarget target) {
			return targets.getOrDefault(target, new TargetAvailability(false, "This target is not available here."));
		}

		public List<BuildTarget> visibleTargets() {
			List<BuildTarget> result = new ArrayList<>();
			result.add(BuildTarget.JAR);
			switch (host) {
			case MACOS -> {
				result.add(BuildTarget.MACOS);
				result.add(BuildTarget.LINUX);
			}
			case WINDOWS -> {
				result.add(BuildTarget.WINDOWS);
				result.add(BuildTarget.LINUX);
			}
			case LINUX -> result.add(BuildTarget.LINUX);
			default -> {
			}
			}
			return List.copyOf(result);
		}
	}

	public record BuildRequest(String appName, Path icon, Set<BuildTarget> targets, BuildSettings settings) {
		public BuildRequest {
			appName = appName == null ? "" : appName.trim();
			targets = targets == null || targets.isEmpty() ? Set.of()
					: Collections.unmodifiableSet(EnumSet.copyOf(targets));
			settings = settings == null ? BuildSettings.defaults() : settings.copy();
			// Older projects saved this placeholder before they had a concrete application ID.
			if (BuildSettings.DEFAULT_IDENTIFIER.equals(settings.identifier()) || "com.neu.app".equals(settings.identifier())) {
				String component = JarWrapperUtil.sanitizeAppName(appName).toLowerCase(Locale.ROOT)
						.replaceAll("[^a-z0-9]", "");
				if (component.isBlank()) {
					component = "app";
				}
				settings.setIdentifier(com.loom.NeuDistribution.PACKAGE_PREFIX + "." + component);
				settings.setWindowsUpgradeUuid(BuildSettings.stableUpgradeUuid(settings.identifier()));
			}
		}
	}

	public record BuildResult(List<Path> artifacts) {
		public BuildResult {
			artifacts = List.copyOf(artifacts);
		}
	}

	@FunctionalInterface
	public interface ProgressListener {
		void update(String message, float progress);
	}

	private record ProcessResult(int exitCode, String output) {
	}

	private NativeBuildService() {
	}

	public static Capabilities detectCapabilities() {
		return detectCapabilities(true);
	}

	private static Capabilities detectCapabilities(boolean probeOptionalLinux) {
		HostPlatform host = HostPlatform.current();
		Path jpackage = findExecutable(host == HostPlatform.WINDOWS ? "jpackage.exe" : "jpackage");
		if (jpackage == null) {
			jpackage = findJpackageInJavaHomes(host);
		}
		if (jpackage != null && !commandSucceeds(List.of(jpackage.toString(), "--version"), Duration.ofSeconds(4))) {
			jpackage = null;
		}

		EnumMap<BuildTarget, TargetAvailability> targets = new EnumMap<>(BuildTarget.class);
		targets.put(BuildTarget.JAR, new TargetAvailability(true, "Available on every platform"));
		switch (host) {
		case MACOS -> {
			targets.put(BuildTarget.MACOS, localJpackageAvailability(jpackage, "Install a JDK 21 that includes jpackage."));
			Path docker = findDockerExecutable();
			boolean dockerReady = probeOptionalLinux && docker != null && commandSucceeds(
					List.of(docker.toString(), "info", "--format", "{{.ServerVersion}}"), Duration.ofSeconds(12));
			String dockerDetail;
			if (!probeOptionalLinux) {
				dockerDetail = "Linux capability was not requested.";
			} else if (docker == null) {
				dockerDetail = "Docker Desktop's command-line tools were not found.";
			} else if (!dockerReady) {
				dockerDetail = "Docker was found at " + docker + ", but its engine is not ready yet.";
			} else {
				dockerDetail = "Built in Docker as Linux x64 (" + docker + ")";
			}
			targets.put(BuildTarget.LINUX, new TargetAvailability(dockerReady, dockerDetail));
		}
		case WINDOWS -> {
			TargetAvailability local = localJpackageAvailability(jpackage,
					"Install a JDK 21 that includes jpackage and add it to PATH.");
			if (local.available() && !isX64Architecture(System.getProperty("os.arch", ""))) {
				local = new TargetAvailability(false, "Windows native builds currently target x64 computers.");
			}
			if (local.available() && !hasWindowsInstallerTooling()) {
				local = new TargetAvailability(false, "Install WiX Toolset 3 to create the required .msi installer.");
			}
			targets.put(BuildTarget.WINDOWS, local);
			boolean wsl = probeOptionalLinux && commandSucceeds(List.of("wsl.exe", "--exec", "sh", "-lc",
					"test \"$(uname -m)\" = x86_64 && command -v jpackage >/dev/null && command -v fakeroot >/dev/null && command -v dpkg-deb >/dev/null"),
					Duration.ofSeconds(6));
			targets.put(BuildTarget.LINUX, wsl
					? new TargetAvailability(true, "Built with jpackage inside WSL")
					: new TargetAvailability(false, probeOptionalLinux
							? "Install WSL plus Linux jpackage, fakeroot, and dpkg-deb."
							: "Linux capability was not requested."));
		}
		case LINUX -> {
			TargetAvailability linux = localJpackageAvailability(jpackage, "Install a JDK 21 that includes jpackage.");
			if (linux.available() && !isX64Architecture(System.getProperty("os.arch", ""))) {
				linux = new TargetAvailability(false, "Linux native builds currently target x64 computers.");
			}
			if (linux.available() && (findExecutable("fakeroot") == null || findExecutable("dpkg-deb") == null)) {
				linux = new TargetAvailability(false, "Install fakeroot and dpkg-deb to create .deb installers.");
			}
			targets.put(BuildTarget.LINUX, linux);
		}
		default -> {
		}
		}
		targets.put(BuildTarget.CONTAINER, ContainerImageBuilder.availability(null));
		return new Capabilities(host, jpackage, targets);
	}

	private static TargetAvailability localJpackageAvailability(Path jpackage, String unavailableMessage) {
		return jpackage == null ? new TargetAvailability(false, unavailableMessage)
				: new TargetAvailability(true, "Uses " + jpackage);
	}

	/**
	 * Packages an already-created executable JAR. The caller owns creating the JAR
	 * because it embeds the currently open graph.
	 */
	public static BuildResult packageJar(Path jar, Path buildRoot, BuildRequest request, ProgressListener listener)
			throws Exception {
		if (jar == null || !Files.isRegularFile(jar)) {
			throw new IOException("Executable JAR was not created: " + jar);
		}
		if (request.appName().isBlank()) {
			throw new IllegalArgumentException("App name is required.");
		}
		if (request.targets().isEmpty()) {
			throw new IllegalArgumentException("Choose at least one build target.");
		}
		String settingsError = request.settings().validate();
		if (settingsError != null) {
			throw new IllegalArgumentException(settingsError);
		}
		if (request.icon() != null && !Files.isRegularFile(request.icon())) {
			throw new IllegalArgumentException("Icon file does not exist: " + request.icon());
		}

		String safeName = JarWrapperUtil.sanitizeAppName(request.appName());
		Path appRoot = buildRoot.toAbsolutePath().normalize().resolve(safeName);
		if (request.icon() != null) {
			progress(listener, "Embedding application icon in executable JAR", 0.25f);
			embedRuntimeIcon(jar, request.icon());
		}
		List<Path> artifacts = new ArrayList<>();
		artifacts.add(jar.toAbsolutePath().normalize());

		// Container images are assembled by ContainerImageBuilder from the project, not by jpackage
		List<BuildTarget> nativeTargets = request.targets().stream()
				.filter(target -> target != BuildTarget.JAR && target != BuildTarget.CONTAINER).toList();
		if (nativeTargets.isEmpty()) {
			progress(listener, "Build complete", 1f);
			return new BuildResult(artifacts);
		}
		Files.createDirectories(appRoot);
		Capabilities capabilities = detectCapabilities(request.targets().contains(BuildTarget.LINUX));
		for (BuildTarget target : nativeTargets) {
			TargetAvailability availability = capabilities.availability(target);
			if (!availability.available()) {
				throw new IllegalStateException(target.label() + " is unavailable. " + availability.detail());
			}
		}
		int total = Math.max(1, nativeTargets.size());
		for (int index = 0; index < nativeTargets.size(); index++) {
			BuildTarget target = nativeTargets.get(index);
			float start = 0.45f + (0.5f * index / total);
			progress(listener, "Packaging " + target.label(), start);
			switch (target) {
			case MACOS -> artifacts.addAll(packageLocal(jar, appRoot, request, capabilities.jpackage(), HostPlatform.MACOS,
					listener));
			case WINDOWS -> artifacts.addAll(packageLocal(jar, appRoot, request, capabilities.jpackage(),
					HostPlatform.WINDOWS, listener));
			case LINUX -> {
				if (capabilities.host() == HostPlatform.LINUX) {
					artifacts.addAll(packageLocal(jar, appRoot, request, capabilities.jpackage(), HostPlatform.LINUX,
							listener));
				} else if (capabilities.host() == HostPlatform.MACOS) {
					artifacts.addAll(packageLinuxWithDocker(jar, appRoot, request, listener));
				} else if (capabilities.host() == HostPlatform.WINDOWS) {
					artifacts.addAll(packageLinuxWithWsl(jar, appRoot, request, listener));
				}
			}
			default -> {
			}
			}
		}
		progress(listener, "Build complete", 1f);
		return new BuildResult(artifacts);
	}

	private static List<Path> packageLocal(Path jar, Path appRoot, BuildRequest request, Path jpackage,
			HostPlatform platform, ProgressListener listener) throws Exception {
		if (jpackage == null) {
			throw new IOException("jpackage is not available.");
		}
		String slug = platform.name().toLowerCase(Locale.ROOT);
		String appName = JarWrapperUtil.sanitizeAppName(request.appName());
		Path output = appRoot.resolve(slug);
		Path work = appRoot.resolve(".work-" + slug);
		cleanDirectory(output, appRoot);
		cleanDirectory(work, appRoot);
		Files.createDirectories(output);
		Path input = Files.createDirectories(work.resolve("input"));
		Path stagedJar = input.resolve(appName + ".jar");
		Files.copy(jar, stagedJar, StandardCopyOption.REPLACE_EXISTING);
		Path icon = prepareIcon(request.icon(), platform, work, appName);

		List<String> args = commonJpackageArgs(jpackage, request, appName, input, stagedJar, icon, platform);
		List<String> appImageCommand = new ArrayList<>(args);
		appImageCommand.add("--type");
		appImageCommand.add("app-image");
		appImageCommand.add("--dest");
		appImageCommand.add(output.toString());
		runRequired(appImageCommand, work, listener);

		Path appImage = platform == HostPlatform.MACOS ? output.resolve(appName + ".app") : output.resolve(appName);
		if (!Files.exists(appImage)) {
			throw new IOException("jpackage completed but the native application was not found at " + appImage);
		}
		if (platform == HostPlatform.MACOS) {
			progress(listener, "Adding macOS local-network permission", 0.79f);
			boolean launcherChanged = setMacosLauncherUuid(appImage, appName, request.settings().identifier());
			boolean plistChanged = addMacosLocalNetworkUsageDescription(appImage);
			if (launcherChanged || plistChanged) {
				runRequired(List.of("/usr/bin/codesign", "--force", "--sign", "-", appImage.toString()), work,
						listener);
			}
		}

		String installerType = switch (platform) {
		case MACOS -> "dmg";
		case WINDOWS -> "msi";
		case LINUX -> "deb";
		default -> throw new IllegalArgumentException("Unsupported local packaging platform: " + platform);
		};
		progress(listener, "Creating ." + installerType + " installer", 0.82f);
		List<String> installer = new ArrayList<>();
		installer.add(jpackage.toString());
		installer.add("--verbose");
		installer.add("--type");
		installer.add(installerType);
		installer.add("--app-image");
		installer.add(appImage.toString());
		installer.add("--name");
		installer.add(appName);
		installer.add("--app-version");
		installer.add(request.settings().appVersion());
		installer.add("--dest");
		installer.add(output.toString());
		addInstallerPlatformArgs(installer, request.settings(), platform, appName);
		runRequired(installer, work, listener);

		Path installerArtifact = findArtifact(output, "." + installerType);
		if (installerArtifact == null) {
			throw new IOException("jpackage did not create the expected ." + installerType + " installer.");
		}
		List<Path> result = new ArrayList<>();
		result.add(appImage);
		if (platform == HostPlatform.WINDOWS) {
			Path exe = appImage.resolve(appName + ".exe");
			if (!Files.isRegularFile(exe)) {
				throw new IOException("Windows application image is missing " + exe.getFileName());
			}
			result.add(exe);
		} else if (platform == HostPlatform.LINUX) {
			Path executable = appImage.resolve("bin").resolve(appName);
			if (!Files.isRegularFile(executable)) {
				throw new IOException("Linux application image is missing " + executable);
			}
			result.add(executable);
		}
		result.add(installerArtifact);
		deleteTree(work);
		return result;
	}

	/**
	 * Gives each ad-hoc jpackage launcher a stable UUID derived from its bundle ID.
	 * jpackage otherwise reuses one Mach-O UUID for every generated launcher, which
	 * causes macOS Local Network privacy to attribute unrelated Neu apps to whichever
	 * bundle registered that UUID first.
	 */
	static boolean setMacosLauncherUuid(Path appImage, String appName, String identifier) throws IOException {
		Path launcher = appImage.resolve("Contents").resolve("MacOS").resolve(appName);
		if (!Files.isRegularFile(launcher)) {
			throw new IOException("macOS application is missing its native launcher: " + launcher);
		}
		byte[] executable = Files.readAllBytes(launcher);
		if (executable.length < 32) {
			throw new IOException("macOS application has an invalid native launcher: " + launcher);
		}

		ByteBuffer machO = ByteBuffer.wrap(executable).order(ByteOrder.LITTLE_ENDIAN);
		if (machO.getInt(0) != MACH_O_64_MAGIC) {
			throw new IOException("Unsupported macOS launcher format: " + launcher);
		}
		int commandCount = machO.getInt(16);
		int commandOffset = 32;
		byte[] desiredUuid = uuidBytes(UUID.nameUUIDFromBytes(
				("neu-macos-launcher:" + identifier).getBytes(StandardCharsets.UTF_8)));
		for (int index = 0; index < commandCount; index++) {
			if (commandOffset < 0 || commandOffset > executable.length - 8) {
				break;
			}
			int command = machO.getInt(commandOffset);
			int commandSize = machO.getInt(commandOffset + 4);
			if (commandSize < 8 || commandSize > executable.length - commandOffset) {
				break;
			}
			if (command == MACH_O_LC_UUID && commandSize >= 24) {
				int uuidOffset = commandOffset + 8;
				boolean changed = false;
				for (int byteIndex = 0; byteIndex < desiredUuid.length; byteIndex++) {
					if (executable[uuidOffset + byteIndex] != desiredUuid[byteIndex]) {
						changed = true;
					}
					executable[uuidOffset + byteIndex] = desiredUuid[byteIndex];
				}
				if (changed) {
					Files.write(launcher, executable);
				}
				return changed;
			}
			commandOffset += commandSize;
		}
		throw new IOException("macOS application launcher has no LC_UUID command: " + launcher);
	}

	private static byte[] uuidBytes(UUID uuid) {
		return ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
				.putLong(uuid.getMostSignificantBits())
				.putLong(uuid.getLeastSignificantBits())
				.array();
	}

	/**
	 * Adds the privacy text macOS needs before it will prompt a generated app for
	 * local-network access. Command-line JARs are exempt from this permission, so a
	 * graph that talks to a LAN service can otherwise work as a JAR and silently
	 * fail after being wrapped as an app bundle.
	 */
	static boolean addMacosLocalNetworkUsageDescription(Path appImage) throws IOException {
		Path infoPlist = appImage.resolve("Contents").resolve("Info.plist");
		if (!Files.isRegularFile(infoPlist)) {
			throw new IOException("macOS application is missing Contents/Info.plist: " + appImage);
		}
		String plist = Files.readString(infoPlist, StandardCharsets.UTF_8);
		if (plist.contains("<key>NSLocalNetworkUsageDescription</key>")) {
			return false;
		}
		int rootDictionaryEnd = plist.lastIndexOf("</dict>");
		if (rootDictionaryEnd < 0) {
			throw new IOException("macOS application has an invalid Info.plist: " + infoPlist);
		}
		String entry = "  <key>NSLocalNetworkUsageDescription</key>\n"
				+ "  <string>" + MACOS_LOCAL_NETWORK_USAGE_DESCRIPTION + "</string>\n";
		Files.writeString(infoPlist, plist.substring(0, rootDictionaryEnd) + entry
				+ plist.substring(rootDictionaryEnd), StandardCharsets.UTF_8);
		return true;
	}

	private static List<String> commonJpackageArgs(Path jpackage, BuildRequest request, String appName, Path input,
			Path stagedJar, Path icon, HostPlatform platform) {
		BuildSettings settings = request.settings();
		List<String> args = new ArrayList<>();
		Collections.addAll(args, jpackage.toString(), "--verbose", "--name", appName, "--app-version",
				settings.appVersion(), "--input", input.toString(), "--main-jar", stagedJar.getFileName().toString(),
				"--vendor", settings.vendor(), "--description", settings.description(), "--add-modules", REQUIRED_MODULES);
		if (icon != null) {
			Collections.addAll(args, "--icon", icon.toString());
		}
		if (!settings.javaOptions().isBlank()) {
			Collections.addAll(args, "--java-options", settings.javaOptions());
		}
		switch (platform) {
		case MACOS -> Collections.addAll(args, "--mac-package-identifier", settings.identifier());
		case WINDOWS -> {
			if (settings.windowsConsole()) {
				args.add("--win-console");
			}
		}
		default -> {
		}
		}
		return args;
	}

	private static void addInstallerPlatformArgs(List<String> command, BuildSettings settings, HostPlatform platform,
			String appName) {
		switch (platform) {
		case MACOS -> Collections.addAll(command, "--mac-package-identifier", settings.identifier());
		case WINDOWS -> {
			Collections.addAll(command, "--win-menu", "--win-shortcut", "--win-upgrade-uuid",
					settings.windowsUpgradeUuid());
			if (settings.windowsPerUser()) {
				command.add("--win-per-user-install");
			}
		}
		case LINUX -> Collections.addAll(command, "--linux-package-name", linuxPackageName(appName),
				"--linux-shortcut");
		default -> {
		}
		}
	}

	private static List<Path> packageLinuxWithDocker(Path jar, Path appRoot, BuildRequest request,
			ProgressListener listener) throws Exception {
		Path docker = requireDockerExecutable();
		String appName = JarWrapperUtil.sanitizeAppName(request.appName());
		Path output = appRoot.resolve("linux");
		Path work = appRoot.resolve(".work-linux-docker");
		cleanDirectory(output, appRoot);
		cleanDirectory(work, appRoot);
		Files.createDirectories(output);
		Files.createDirectories(work);
		Path input = Files.createDirectories(work.resolve("input"));
		Files.copy(jar, input.resolve("app.jar"), StandardCopyOption.REPLACE_EXISTING);
		Path icon = prepareIcon(request.icon(), HostPlatform.LINUX, input, appName);
		ensureDockerImage(docker, work, listener);
		String hostUid = captureRequired(List.of("id", "-u"), null).trim();
		String hostGid = captureRequired(List.of("id", "-g"), null).trim();

		List<String> command = new ArrayList<>();
		Collections.addAll(command, docker.toString(), "run", "--rm", "--platform", "linux/amd64", "-v",
				input.toAbsolutePath() + ":/work/input:ro", "-v", output.toAbsolutePath() + ":/work/out", "-e",
				"APP_NAME=" + appName, "-e", "VERSION=" + request.settings().appVersion(), "-e",
				"VENDOR=" + request.settings().vendor(), "-e", "DESCRIPTION=" + request.settings().description(), "-e",
				"JAVA_OPTIONS=" + request.settings().javaOptions(), "-e", "PKG=" + linuxPackageName(appName), "-e",
				"ICON=" + (icon == null ? "" : "/work/input/" + icon.getFileName()), "-e", "HOST_UID=" + hostUid,
				"-e", "HOST_GID=" + hostGid, LINUX_DOCKER_IMAGE, "bash", "-lc",
				linuxContainerScript());
		runRequired(command, work, listener);

		Path appImage = output.resolve(appName);
		Path executable = appImage.resolve("bin").resolve(appName);
		Path deb = findArtifact(output, ".deb");
		Path portable = output.resolve(appName + "-linux-x64.tar.gz");
		if (!Files.isRegularFile(executable) || deb == null || !Files.isRegularFile(portable)) {
			throw new IOException("Docker completed without producing the Linux app, .deb, and portable archive.");
		}
		deleteTree(work);
		return List.of(appImage, executable, deb, portable);
	}

	private static String linuxContainerScript() {
		return "set -euo pipefail\n"
				+ "args=(--name \"$APP_NAME\" --app-version \"$VERSION\" --input /work/input --main-jar app.jar "
				+ "--vendor \"$VENDOR\" --description \"$DESCRIPTION\" --add-modules \"" + REQUIRED_MODULES + "\")\n"
				+ "[ -z \"$ICON\" ] || args+=(--icon \"$ICON\")\n"
				+ "[ -z \"$JAVA_OPTIONS\" ] || args+=(--java-options \"$JAVA_OPTIONS\")\n"
				+ "jpackage --type app-image --dest /work/out \"${args[@]}\"\n"
				+ "tar -C /work/out -czf \"/work/out/$APP_NAME-linux-x64.tar.gz\" \"$APP_NAME\"\n"
				+ "mkdir -p /tmp/neu-deb\n"
				+ "jpackage --type deb --app-image \"/work/out/$APP_NAME\" --name \"$APP_NAME\" "
				+ "--app-version \"$VERSION\" --linux-package-name \"$PKG\" --linux-shortcut --dest /tmp/neu-deb\n"
				+ "cp /tmp/neu-deb/*.deb /work/out/\n"
				+ "dpkg-deb --info /work/out/*.deb >/dev/null\n"
				+ "chown -R \"$HOST_UID:$HOST_GID\" /work/out\n";
	}

	private static List<Path> packageLinuxWithWsl(Path jar, Path appRoot, BuildRequest request,
			ProgressListener listener) throws Exception {
		String appName = JarWrapperUtil.sanitizeAppName(request.appName());
		Path output = appRoot.resolve("linux");
		Path work = appRoot.resolve(".work-linux-wsl");
		cleanDirectory(output, appRoot);
		cleanDirectory(work, appRoot);
		Files.createDirectories(output);
		Files.createDirectories(work);
		Files.copy(jar, work.resolve("app.jar"), StandardCopyOption.REPLACE_EXISTING);
		Path icon = prepareIcon(request.icon(), HostPlatform.LINUX, work, appName);
		String wslInput = captureRequired(List.of("wsl.exe", "--exec", "wslpath", "-a", work.toString()), null).trim();
		String wslOutput = captureRequired(List.of("wsl.exe", "--exec", "wslpath", "-a", output.toString()), null).trim();

		String script = "set -euo pipefail\n"
				+ "scratch=$(mktemp -d)\ntrap 'rm -rf \"$scratch\"' EXIT\nmkdir -p \"$scratch/input\" \"$scratch/out\" \"$scratch/deb\"\n"
				+ "cp \"$HOST_INPUT/app.jar\" \"$scratch/input/app.jar\"\n"
				+ "args=(--name \"$APP_NAME\" --app-version \"$VERSION\" --input \"$scratch/input\" --main-jar app.jar "
				+ "--vendor \"$VENDOR\" --description \"$DESCRIPTION\" --add-modules \"" + REQUIRED_MODULES + "\")\n"
				+ "if [ -n \"$ICON_FILE\" ]; then cp \"$HOST_INPUT/$ICON_FILE\" \"$scratch/icon.png\"; args+=(--icon \"$scratch/icon.png\"); fi\n"
				+ "[ -z \"$JAVA_OPTIONS\" ] || args+=(--java-options \"$JAVA_OPTIONS\")\n"
				+ "jpackage --type app-image --dest \"$scratch/out\" \"${args[@]}\"\n"
				+ "tar -C \"$scratch/out\" -czf \"$HOST_OUTPUT/$APP_NAME-linux-x64.tar.gz\" \"$APP_NAME\"\n"
				+ "jpackage --type deb --app-image \"$scratch/out/$APP_NAME\" --name \"$APP_NAME\" --app-version \"$VERSION\" "
				+ "--linux-package-name \"$PKG\" --linux-shortcut --dest \"$scratch/deb\"\n"
				+ "cp \"$scratch\"/deb/*.deb \"$HOST_OUTPUT/\"\n";
		List<String> command = new ArrayList<>();
		Collections.addAll(command, "wsl.exe", "--exec", "env", "HOST_INPUT=" + wslInput, "HOST_OUTPUT=" + wslOutput,
				"APP_NAME=" + appName, "VERSION=" + request.settings().appVersion(), "VENDOR=" + request.settings().vendor(),
				"DESCRIPTION=" + request.settings().description(), "JAVA_OPTIONS=" + request.settings().javaOptions(),
				"PKG=" + linuxPackageName(appName), "ICON_FILE=" + (icon == null ? "" : icon.getFileName().toString()),
				"bash", "-lc", script);
		runRequired(command, work, listener);
		Path deb = findArtifact(output, ".deb");
		Path portable = output.resolve(appName + "-linux-x64.tar.gz");
		if (deb == null || !Files.isRegularFile(portable)) {
			throw new IOException("WSL completed without producing the Linux .deb and portable application archive.");
		}
		deleteTree(work);
		return List.of(deb, portable);
	}

	private static void ensureDockerImage(Path docker, Path work, ProgressListener listener) throws Exception {
		if (commandSucceeds(List.of(docker.toString(), "image", "inspect", LINUX_DOCKER_IMAGE),
				Duration.ofSeconds(8))) {
			return;
		}
		progress(listener, "Preparing the Linux build container (first build only)", 0.55f);
		Path dockerContext = Files.createDirectories(work.resolve("docker"));
		String dockerfile = "FROM eclipse-temurin:21-jdk\n"
				+ "RUN apt-get update && apt-get install -y --no-install-recommends "
				+ "fakeroot binutils libarchive-tools ca-certificates && rm -rf /var/lib/apt/lists/*\n"
				+ "COPY dpkg-deb /usr/local/bin/dpkg-deb\n"
				+ "RUN chmod 0755 /usr/local/bin/dpkg-deb\n";
		Files.writeString(dockerContext.resolve("Dockerfile"), dockerfile, StandardCharsets.UTF_8);
		Files.writeString(dockerContext.resolve("dpkg-deb"), linuxDpkgDebWrapperScript(), StandardCharsets.UTF_8);
		runRequired(List.of(docker.toString(), "build", "--platform", "linux/amd64", "-t", LINUX_DOCKER_IMAGE,
				dockerContext.toString()), dockerContext, listener);
	}

	/** Avoids GNU tar failures under Docker Desktop's amd64 Rosetta emulation. */
	private static String linuxDpkgDebWrapperScript() {
		return """
				#!/usr/bin/env bash
				set -euo pipefail
				if [[ "${1:-}" != "-b" && "${1:-}" != "--build" ]] || [[ $# -ne 3 ]]; then
				    exec /usr/bin/dpkg-deb "$@"
				fi
				package_root="$2"
				output="$3"
				[[ -d "$package_root/DEBIAN" ]] || exec /usr/bin/dpkg-deb "$@"
				scratch="$(mktemp -d)"
				trap 'rm -rf "$scratch"' EXIT
				printf '2.0\n' > "$scratch/debian-binary"
				bsdtar -czf "$scratch/control.tar.gz" --format pax \
				    --uid 0 --gid 0 --uname root --gname root \
				    -C "$package_root/DEBIAN" .
				bsdtar -czf "$scratch/data.tar.gz" --format pax \
				    --uid 0 --gid 0 --uname root --gname root \
				    --exclude './DEBIAN' -C "$package_root" .
				archive="$scratch/package.deb"
				(cd "$scratch" && /usr/bin/ar -qc "$archive" debian-binary control.tar.gz data.tar.gz)
				mv "$archive" "$output"
				""";
	}

	static Path prepareIcon(Path source, HostPlatform platform, Path work, String appName) throws Exception {
		if (source == null) {
			return null;
		}
		String lower = source.getFileName().toString().toLowerCase(Locale.ROOT);
		if (platform == HostPlatform.MACOS && lower.endsWith(".icns")) {
			return Files.copy(source, work.resolve(appName + ".icns"), StandardCopyOption.REPLACE_EXISTING);
		}
		if (platform == HostPlatform.WINDOWS && lower.endsWith(".ico")) {
			return Files.copy(source, work.resolve(appName + ".ico"), StandardCopyOption.REPLACE_EXISTING);
		}
		BufferedImage image = readIconSource(source);
		if (platform == HostPlatform.MACOS) {
			Path output = work.resolve(appName + ".icns");
			writeIcns(image, output);
			return output;
		}
		if (platform == HostPlatform.WINDOWS) {
			Path output = work.resolve(appName + ".ico");
			writePngIco(image, output);
			return output;
		}
		Path output = work.resolve(appName + ".png");
		ImageIO.write(resize(image, 512), "png", output.toFile());
		return output;
	}

	/** Replaces the image loaded by the packaged Neu runtime when its window opens. */
	private static void embedRuntimeIcon(Path jar, Path source) throws IOException {
		BufferedImage image = resize(readIconSource(source), 512);
		try (FileSystem jarFileSystem = FileSystems.newFileSystem(jar, Map.of())) {
			Path iconEntry = jarFileSystem.getPath("/icon.png");
			try (OutputStream output = Files.newOutputStream(iconEntry)) {
				if (!ImageIO.write(image, "png", output)) {
					throw new IOException("PNG image writer is unavailable.");
				}
			}
		}
	}

	private static BufferedImage readIconSource(Path source) throws IOException {
		Path resolved = source.toAbsolutePath().normalize();
		byte[] data;
		try {
			data = Files.readAllBytes(resolved);
		} catch (IOException error) {
			throw new IOException("Could not read application icon: " + resolved
					+ ". Re-select the icon in the Build window and try again.", error);
		}

		BufferedImage image;
		try (ByteArrayInputStream input = new ByteArrayInputStream(data)) {
			image = ImageIO.read(input);
		} catch (IOException ignored) {
			// ICO and ICNS are decoded by the container-specific fallbacks below.
			image = null;
		}
		if (image != null) {
			return image;
		}
		String lower = resolved.getFileName().toString().toLowerCase(Locale.ROOT);
		if (lower.endsWith(".ico")) {
			image = readPngFromIco(data);
		} else if (lower.endsWith(".icns")) {
			image = readPngFromIcns(data);
		}
		if (image == null) {
			throw new IOException("Unsupported application icon: " + resolved
					+ ". Choose PNG, JPEG, ICO, or ICNS as appropriate.");
		}
		return image;
	}

	private static BufferedImage readPngFromIco(byte[] data) throws IOException {
		if (data.length < 6 || littleEndianShort(data, 0) != 0 || littleEndianShort(data, 2) != 1) {
			return null;
		}
		int count = littleEndianShort(data, 4);
		BufferedImage best = null;
		for (int index = 0; index < count; index++) {
			int entry = 6 + index * 16;
			if (entry + 16 > data.length) {
				break;
			}
			long length = littleEndianInt(data, entry + 8);
			long offset = littleEndianInt(data, entry + 12);
			if (length <= 0 || offset < 0 || offset + length > data.length || length > Integer.MAX_VALUE) {
				continue;
			}
			BufferedImage candidate = ImageIO
					.read(new ByteArrayInputStream(data, (int) offset, (int) length));
			if (candidate != null && (best == null
					|| candidate.getWidth() * candidate.getHeight() > best.getWidth() * best.getHeight())) {
				best = candidate;
			}
		}
		return best;
	}

	private static BufferedImage readPngFromIcns(byte[] data) throws IOException {
		if (data.length < 8 || data[0] != 'i' || data[1] != 'c' || data[2] != 'n' || data[3] != 's') {
			return null;
		}
		BufferedImage best = null;
		int offset = 8;
		while (offset + 8 <= data.length) {
			long length = bigEndianInt(data, offset + 4);
			if (length < 8 || offset + length > data.length || length > Integer.MAX_VALUE) {
				break;
			}
			BufferedImage candidate = ImageIO
					.read(new ByteArrayInputStream(data, offset + 8, (int) length - 8));
			if (candidate != null && (best == null
					|| candidate.getWidth() * candidate.getHeight() > best.getWidth() * best.getHeight())) {
				best = candidate;
			}
			offset += (int) length;
		}
		return best;
	}

	private static int littleEndianShort(byte[] data, int offset) {
		return (data[offset] & 0xff) | ((data[offset + 1] & 0xff) << 8);
	}

	private static long littleEndianInt(byte[] data, int offset) {
		return (data[offset] & 0xffL) | ((data[offset + 1] & 0xffL) << 8)
				| ((data[offset + 2] & 0xffL) << 16) | ((data[offset + 3] & 0xffL) << 24);
	}

	private static long bigEndianInt(byte[] data, int offset) {
		return ((data[offset] & 0xffL) << 24) | ((data[offset + 1] & 0xffL) << 16)
				| ((data[offset + 2] & 0xffL) << 8) | (data[offset + 3] & 0xffL);
	}

	private static BufferedImage resize(BufferedImage source, int size) {
		BufferedImage result = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = result.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			double scale = Math.min(size / (double) source.getWidth(), size / (double) source.getHeight());
			int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
			int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
			int x = (size - width) / 2;
			int y = (size - height) / 2;
			graphics.drawImage(source, x, y, width, height, null);
		} finally {
			graphics.dispose();
		}
		return result;
	}

	/** Writes a PNG-compressed, multi-resolution Windows ICO. */
	private static void writePngIco(BufferedImage image, Path output) throws IOException {
		int[] sizes = { 16, 32, 48, 64, 128, 256 };
		List<byte[]> images = new ArrayList<>();
		for (int size : sizes) {
			ByteArrayOutputStream png = new ByteArrayOutputStream();
			ImageIO.write(resize(image, size), "png", png);
			images.add(png.toByteArray());
		}
		try (OutputStream stream = Files.newOutputStream(output)) {
			writeShort(stream, 0);
			writeShort(stream, 1);
			writeShort(stream, sizes.length);
			int offset = 6 + sizes.length * 16;
			for (int index = 0; index < sizes.length; index++) {
				int size = sizes[index];
				byte[] data = images.get(index);
				stream.write(size == 256 ? 0 : size);
				stream.write(size == 256 ? 0 : size);
				stream.write(0);
				stream.write(0);
				writeShort(stream, 1);
				writeShort(stream, 32);
				writeInt(stream, data.length);
				writeInt(stream, offset);
				offset += data.length;
			}
			for (byte[] data : images) {
				stream.write(data);
			}
		}
	}

	/** Writes a modern ICNS container whose icon chunks are PNG-compressed. */
	static void writeIcns(BufferedImage image, Path output) throws IOException {
		String[] types = { "icp4", "icp5", "icp6", "ic07", "ic08", "ic09", "ic10" };
		int[] sizes = { 16, 32, 64, 128, 256, 512, 1024 };
		ByteArrayOutputStream chunks = new ByteArrayOutputStream();
		for (int index = 0; index < types.length; index++) {
			ByteArrayOutputStream png = new ByteArrayOutputStream();
			ImageIO.write(resize(image, sizes[index]), "png", png);
			byte[] data = png.toByteArray();
			chunks.write(types[index].getBytes(StandardCharsets.US_ASCII));
			writeBigEndianInt(chunks, data.length + 8);
			chunks.write(data);
		}
		byte[] body = chunks.toByteArray();
		try (OutputStream stream = Files.newOutputStream(output)) {
			stream.write("icns".getBytes(StandardCharsets.US_ASCII));
			writeBigEndianInt(stream, body.length + 8);
			stream.write(body);
		}
	}

	private static void writeShort(OutputStream stream, int value) throws IOException {
		stream.write(value & 0xff);
		stream.write((value >>> 8) & 0xff);
	}

	private static void writeInt(OutputStream stream, int value) throws IOException {
		stream.write(value & 0xff);
		stream.write((value >>> 8) & 0xff);
		stream.write((value >>> 16) & 0xff);
		stream.write((value >>> 24) & 0xff);
	}

	private static void writeBigEndianInt(OutputStream stream, int value) throws IOException {
		stream.write((value >>> 24) & 0xff);
		stream.write((value >>> 16) & 0xff);
		stream.write((value >>> 8) & 0xff);
		stream.write(value & 0xff);
	}

	private static Path findJpackageInJavaHomes(HostPlatform host) {
		String executable = host == HostPlatform.WINDOWS ? "jpackage.exe" : "jpackage";
		List<String> homes = new ArrayList<>();
		homes.add(System.getProperty("java.home", ""));
		homes.add(System.getenv("JAVA_HOME"));
		for (String home : homes) {
			if (home == null || home.isBlank()) {
				continue;
			}
			Path candidate = Path.of(home).resolve("bin").resolve(executable);
			if (Files.isRegularFile(candidate)) {
				return candidate.toAbsolutePath();
			}
		}
		return null;
	}

	static Path findExecutable(String name) {
		if (name == null || name.isBlank()) {
			return null;
		}
		Path direct = Path.of(name);
		if (direct.isAbsolute() && Files.isRegularFile(direct)) {
			return direct;
		}
		String path = System.getenv("PATH");
		if (path == null) {
			return null;
		}
		for (String entry : path.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
			if (entry.isBlank()) {
				continue;
			}
			Path candidate = Path.of(entry).resolve(name);
			if (Files.isRegularFile(candidate) && (HostPlatform.current() == HostPlatform.WINDOWS || Files.isExecutable(candidate))) {
				return candidate.toAbsolutePath();
			}
		}
		return null;
	}

	static Path findDockerExecutable() {
		Path fromPath = findExecutable(HostPlatform.current() == HostPlatform.WINDOWS ? "docker.exe" : "docker");
		if (fromPath != null) {
			return fromPath;
		}
		List<Path> candidates = new ArrayList<>();
		if (HostPlatform.current() == HostPlatform.MACOS) {
			candidates.add(Path.of("/Applications/Docker.app/Contents/Resources/bin/docker"));
			candidates.add(Path.of("/usr/local/bin/docker"));
			candidates.add(Path.of("/opt/homebrew/bin/docker"));
			String userHome = System.getProperty("user.home", "");
			if (!userHome.isBlank()) {
				candidates.add(Path.of(userHome, ".docker", "bin", "docker"));
			}
		} else if (HostPlatform.current() == HostPlatform.WINDOWS) {
			String programFiles = System.getenv("ProgramFiles");
			if (programFiles != null && !programFiles.isBlank()) {
				candidates.add(Path.of(programFiles, "Docker", "Docker", "resources", "bin", "docker.exe"));
			}
		}
		for (Path candidate : candidates) {
			if (Files.isRegularFile(candidate)
					&& (HostPlatform.current() == HostPlatform.WINDOWS || Files.isExecutable(candidate))) {
				return candidate.toAbsolutePath();
			}
		}
		return null;
	}

	private static Path requireDockerExecutable() throws IOException {
		Path docker = findDockerExecutable();
		if (docker == null) {
			throw new IOException("Docker Desktop's command-line tools were not found.");
		}
		return docker;
	}

	private static boolean hasWindowsInstallerTooling() {
		if (findExecutable("candle.exe") != null && findExecutable("light.exe") != null) {
			return true;
		}
		return findWindowsWixBin() != null;
	}

	private static Path findWindowsWixBin() {
		String programFiles = System.getenv("ProgramFiles(x86)");
		if (programFiles == null || programFiles.isBlank()) {
			return null;
		}
		File root = new File(programFiles);
		File[] installs = root.listFiles(file -> file.isDirectory() && file.getName().startsWith("WiX Toolset v3"));
		if (installs == null) {
			return null;
		}
		for (File install : installs) {
			Path bin = install.toPath().resolve("bin");
			if (Files.isRegularFile(bin.resolve("candle.exe")) && Files.isRegularFile(bin.resolve("light.exe"))) {
				return bin;
			}
		}
		return null;
	}

	private static boolean commandSucceeds(List<String> command, Duration timeout) {
		try {
			ProcessBuilder builder = new ProcessBuilder(command);
			configureProcessEnvironment(builder, command);
			builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
			builder.redirectError(ProcessBuilder.Redirect.DISCARD);
			Process process = builder.start();
			if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				process.destroyForcibly();
				return false;
			}
			return process.exitValue() == 0;
		} catch (Exception ignored) {
			return false;
		}
	}

	private static ProcessResult run(List<String> command, Path workDirectory, ProgressListener listener)
			throws IOException, InterruptedException {
		ProcessBuilder builder = new ProcessBuilder(command);
		configureProcessEnvironment(builder, command);
		if (workDirectory != null) {
			builder.directory(workDirectory.toFile());
		}
		builder.redirectErrorStream(true);
		Process process = builder.start();
		StringBuilder output = new StringBuilder();
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				output.append(line).append('\n');
				progress(listener, line, -1f);
			}
		}
		return new ProcessResult(process.waitFor(), output.toString());
	}

	static void configureProcessEnvironment(ProcessBuilder builder, List<String> command) {
		List<Path> requiredPaths = new ArrayList<>();
		if (command != null && !command.isEmpty()) {
			try {
				Path executable = Path.of(command.get(0));
				if (executable.isAbsolute() && executable.getParent() != null) {
					requiredPaths.add(executable.getParent());
					try {
						Path realExecutable = executable.toRealPath();
						if (realExecutable.getParent() != null) {
							requiredPaths.add(realExecutable.getParent());
						}
					} catch (IOException ignored) {
					}
				}
			} catch (Exception ignored) {
			}
		}
		if (HostPlatform.current() == HostPlatform.WINDOWS) {
			Path wixBin = findWindowsWixBin();
			if (wixBin != null) {
				requiredPaths.add(wixBin);
			}
		}

		String currentPath = builder.environment().getOrDefault("PATH", "");
		List<String> entries = new ArrayList<>();
		for (Path required : requiredPaths) {
			String entry = required.toAbsolutePath().normalize().toString();
			if (!entries.contains(entry)) {
				entries.add(entry);
			}
		}
		if (!currentPath.isBlank()) {
			Collections.addAll(entries, currentPath.split(java.util.regex.Pattern.quote(File.pathSeparator)));
		}
		if (!entries.isEmpty()) {
			builder.environment().put("PATH", String.join(File.pathSeparator, entries));
		}
	}

	private static void runRequired(List<String> command, Path workDirectory, ProgressListener listener)
			throws IOException, InterruptedException {
		ProcessResult result = run(command, workDirectory, listener);
		if (result.exitCode() != 0) {
			String output = result.output();
			if (output.length() > 12000) {
				output = "…\n" + output.substring(output.length() - 12000);
			}
			throw new IOException("Command failed with exit code " + result.exitCode() + ": " + command.get(0)
					+ "\n\n" + output);
		}
	}

	private static String captureRequired(List<String> command, Path workDirectory) throws IOException, InterruptedException {
		ProcessResult result = run(command, workDirectory, null);
		if (result.exitCode() != 0) {
			throw new IOException("Command failed: " + String.join(" ", command) + "\n" + result.output());
		}
		return result.output();
	}

	private static void progress(ProgressListener listener, String message, float progress) {
		if (listener != null) {
			listener.update(message, progress);
		}
	}

	private static Path findArtifact(Path directory, String extension) throws IOException {
		try (var files = Files.list(directory)) {
			return files.filter(Files::isRegularFile)
					.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(extension))
					.max(Comparator.comparingLong(path -> path.toFile().lastModified())).orElse(null);
		}
	}

	static String linuxPackageName(String appName) {
		String result = JarWrapperUtil.sanitizeAppName(appName).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9+.-]", "-")
				.replaceAll("-+", "-").replaceAll("^[^a-z0-9]+", "");
		if (result.isBlank() || !Character.isLetterOrDigit(result.charAt(0))) {
			result = "neu-app";
		}
		return result;
	}

	static boolean isX64Architecture(String architecture) {
		String normalized = architecture == null ? "" : architecture.toLowerCase(Locale.ROOT);
		return normalized.equals("amd64") || normalized.equals("x86_64") || normalized.equals("x86-64");
	}

	private static void cleanDirectory(Path path, Path expectedParent) throws IOException {
		Path normalized = path.toAbsolutePath().normalize();
		Path parent = expectedParent.toAbsolutePath().normalize();
		if (!normalized.startsWith(parent) || normalized.equals(parent)) {
			throw new IOException("Refusing to clean an unsafe build path: " + normalized);
		}
		deleteTree(normalized);
	}

	private static void deleteTree(Path path) throws IOException {
		if (path == null || !Files.exists(path)) {
			return;
		}
		try (var paths = Files.walk(path)) {
			for (Path item : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(item);
			}
		}
	}
}
