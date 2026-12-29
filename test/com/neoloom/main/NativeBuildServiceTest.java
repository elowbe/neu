package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.jar.JarFile;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Graph;
import com.loom.graph.nodes.UiWindowNode;
import com.neoloom.main.NativeBuildService.BuildRequest;
import com.neoloom.main.NativeBuildService.BuildTarget;
import com.neoloom.main.NativeBuildService.Capabilities;
import com.neoloom.main.NativeBuildService.HostPlatform;
import com.neoloom.main.NativeBuildService.TargetAvailability;
import com.neoloom.runtime.GraphAppLauncher;

/** Regression checks for host-gated build targets and metadata. */
public final class NativeBuildServiceTest {

	@Test
	void regression() throws Exception {
		check(HostPlatform.fromOsName("Mac OS X") == HostPlatform.MACOS, "macOS must be detected");
		check(HostPlatform.fromOsName("Darwin") == HostPlatform.MACOS, "Darwin must not be mistaken for Windows");
		check(HostPlatform.fromOsName("Windows 11") == HostPlatform.WINDOWS, "Windows must be detected");
		check(HostPlatform.fromOsName("Linux") == HostPlatform.LINUX, "Linux must be detected");
		check(NativeBuildService.isX64Architecture("amd64") && NativeBuildService.isX64Architecture("x86_64"),
				"common x64 architecture names must be accepted");
		check(!NativeBuildService.isX64Architecture("aarch64"), "unsupported Linux/Windows ARM builds must be gated");
		checkToolDirectoryPropagation();

		check(visible(HostPlatform.MACOS).equals(EnumSet.of(BuildTarget.JAR, BuildTarget.MACOS, BuildTarget.LINUX)),
				"macOS must expose only JAR, macOS, and optional Linux");
		check(visible(HostPlatform.WINDOWS)
				.equals(EnumSet.of(BuildTarget.JAR, BuildTarget.WINDOWS, BuildTarget.LINUX)),
				"Windows must expose only JAR, Windows, and optional Linux");
		check(visible(HostPlatform.LINUX).equals(EnumSet.of(BuildTarget.JAR, BuildTarget.LINUX)),
				"Linux must expose only JAR and Linux");

		BuildSettings defaults = BuildSettings.defaults();
		check(defaults.validate() == null, "default build metadata must be valid");
		defaults.setAppVersion("0.1.0");
		check(defaults.validate() != null, "jpackage-incompatible versions must be rejected");
		defaults.setAppVersion("2.4.1");
		defaults.setIdentifier("not an identifier");
		check(defaults.validate() != null, "invalid package identifiers must be rejected");
		check(BuildSettings.stableUpgradeUuid("com.example.app")
				.equals(BuildSettings.stableUpgradeUuid("com.example.app")), "Windows upgrade UUIDs must be stable");
		checkBuildProfilePersistence();
		checkPortableIconConversion();
		checkMacosLocalNetworkMetadata();
		checkMacosLauncherIdentity();

		check("hello-world".equals(NativeBuildService.linuxPackageName("Hello World")),
				"Linux package names must be Debian-safe");
		EnumSet<BuildTarget> mutableTargets = EnumSet.of(BuildTarget.JAR, BuildTarget.MACOS);
		BuildRequest request = new BuildRequest("Demo", null, mutableTargets, BuildSettings.defaults());
		mutableTargets.clear();
		check(request.targets().contains(BuildTarget.MACOS), "build requests must defensively copy target sets");
		check((com.loom.NeuDistribution.PACKAGE_PREFIX + ".demo").equals(request.settings().identifier()),
				"the default package identifier must include the distribution and app name");
		check(com.loom.NeuDistribution.NAME.equals(request.settings().vendor()), "use the current build identity");
		BuildSettings custom = BuildSettings.defaults();
		custom.setIdentifier("org.example.demo");
		custom.setVendor("Example Studio");
		BuildRequest configured = new BuildRequest("Demo", null, null, custom);
		check(configured.settings().identifier().equals("org.example.demo")
				&& configured.settings().vendor().equals("Example Studio"), "preserve custom packaging metadata");
		checkGraphRuntimeJar();

		System.out.println("Native build service tests passed");
	}

	/** Built apps must be self-contained: launcher, graph, runtime libraries, and every platform's natives. */
	private static void checkGraphRuntimeJar() throws Exception {
		Path work = Files.createTempDirectory("neu-graph-runtime-");
		try {
			Path jar = work.resolve("Runtime.jar");
			Graph project = new Graph();
			new UiWindowNode(project).properties.put("quick_keep-display-awake", true);
			String graph = project.toJSON().toString();
			GraphRuntimeJarBuilder.build(graph, jar);
			try (JarFile runtime = new JarFile(jar.toFile())) {
				check(GraphAppLauncher.class.getName()
						.equals(runtime.getManifest().getMainAttributes().getValue("Main-Class")),
						"graph runtime must launch through Neu's GraphAppLauncher");
				check(graph.equals(new String(runtime.getInputStream(runtime.getEntry("app.neu")).readAllBytes(),
						StandardCharsets.UTF_8)), "graph runtime must embed the built graph as app.neu");
				for (String entry : new String[] { "com/neoloom/runtime/GraphAppLauncher.class",
						"com/loom/graph/Graph.class", "com/loom/graph/nodes/", "com/jinteractive/main/GraphicsPanel.class",
						"com/jinteractive/main/DisplaySleep.class", "org/lwjgl/system/windows/Kernel32.class",
						"org/json/JSONObject.class", "com/formdev/flatlaf/FlatLaf.class", "groovy/lang/GroovyShell.class",
						"io/github/classgraph/ClassGraph.class", "GeistMono-Medium.ttf", "META-INF/neu/LICENSE",
						"linux/x64/org/lwjgl/liblwjgl.so", "windows/x64/org/lwjgl/lwjgl.dll",
						"macos/arm64/org/lwjgl/liblwjgl.dylib", "linux/x64/org/lwjgl/glfw/libglfw.so",
						"com/jinteractive/input/GameInput.class", "com/loom/graph/nodes/InputActionNode.class",
						"com/loom/graph/nodes/WheelFeedbackNode.class", "com/jinteractive/input/TrueForce.class",
						"org/lwjgl/sdl/SDLHaptic.class", "org/lwjgl/sdl/SDLHIDAPI.class",
						"org/lwjgl/sdl/SDLJoystick.class", "linux/x64/org/lwjgl/sdl/libSDL3.so",
						"macos/arm64/org/lwjgl/sdl/libSDL3.dylib", "macos/x64/org/lwjgl/sdl/libSDL3.dylib",
						"windows/x64/org/lwjgl/sdl/SDL3.dll",
						"linux/x64/org/lwjgl/opengl/liblwjgl_opengl.so" }) {
					check(runtime.getEntry(entry) != null, "graph runtime must bundle " + entry);
				}
				check(runtime.getEntry("com/neoloom/main/Neu.class") == null,
						"graph runtime must not bundle Neu's editor");
				check(runtime.stream().noneMatch(entry -> entry.getName().endsWith(".jar")),
						"graph runtime libraries must be flattened rather than nested");
			}
			check("lwjgl-glfw".equals(GraphRuntimeJarBuilder.artifactName(Path.of("lwjgl-glfw-3.3.6-natives-linux.jar"))),
					"classified dependency JARs must resolve to their artifact ID");
			check("json".equals(GraphRuntimeJarBuilder.artifactName(Path.of("json-20250107.jar"))),
					"date-versioned dependency JARs must resolve to their artifact ID");
			check(GraphRuntimeJarBuilder.artifactName(Path.of("json-java.jar")) == null,
					"unversioned JARs have no artifact ID");
		} finally {
			try (var paths = Files.walk(work)) {
				for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		}
	}

	private static void checkMacosLocalNetworkMetadata() throws Exception {
		Path work = Files.createTempDirectory("neu-macos-info-plist-");
		try {
			Path app = work.resolve("Test.app");
			Path infoPlist = app.resolve("Contents").resolve("Info.plist");
			Files.createDirectories(infoPlist.getParent());
			Files.writeString(infoPlist, """
					<?xml version="1.0" encoding="UTF-8"?>
					<plist version="1.0">
					<dict>
					  <key>CFBundleName</key>
					  <string>Test</string>
					</dict>
					</plist>
					""", StandardCharsets.UTF_8);

			check(NativeBuildService.addMacosLocalNetworkUsageDescription(app),
					"macOS builds must add their local-network usage description");
			String updated = Files.readString(infoPlist, StandardCharsets.UTF_8);
			check(updated.contains("<key>NSLocalNetworkUsageDescription</key>"),
					"macOS Info.plist must declare local-network access");
			check(updated.contains(NativeBuildService.MACOS_LOCAL_NETWORK_USAGE_DESCRIPTION),
					"macOS Info.plist must explain why local-network access is needed");
			check(!NativeBuildService.addMacosLocalNetworkUsageDescription(app),
					"macOS local-network metadata insertion must be idempotent");
			check(updated.equals(Files.readString(infoPlist, StandardCharsets.UTF_8)),
					"an existing local-network usage description must be preserved");
		} finally {
			try (var paths = Files.walk(work)) {
				for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		}
	}

	private static void checkMacosLauncherIdentity() throws Exception {
		Path work = Files.createTempDirectory("neu-macos-launcher-");
		try {
			Path app = work.resolve("Test.app");
			Path launcher = app.resolve("Contents").resolve("MacOS").resolve("Test");
			Files.createDirectories(launcher.getParent());
			byte[] executable = new byte[56];
			ByteBuffer machO = ByteBuffer.wrap(executable).order(ByteOrder.LITTLE_ENDIAN);
			machO.putInt(0, 0xfeedfacf);
			machO.putInt(16, 1);
			machO.putInt(20, 24);
			machO.putInt(32, 0x1b);
			machO.putInt(36, 24);
			Files.write(launcher, executable);

			check(NativeBuildService.setMacosLauncherUuid(app, "Test", "com.example.first"),
					"macOS builds must replace jpackage's shared launcher UUID");
			byte[] firstIdentity = Arrays.copyOfRange(Files.readAllBytes(launcher), 40, 56);
			check(!Arrays.equals(firstIdentity, new byte[16]), "the app-specific launcher UUID must not be empty");
			check(!NativeBuildService.setMacosLauncherUuid(app, "Test", "com.example.first"),
					"macOS launcher UUID generation must be stable for the same bundle identifier");
			check(NativeBuildService.setMacosLauncherUuid(app, "Test", "com.example.second"),
					"different bundle identifiers must receive different launcher UUIDs");
			byte[] secondIdentity = Arrays.copyOfRange(Files.readAllBytes(launcher), 40, 56);
			check(!Arrays.equals(firstIdentity, secondIdentity),
					"macOS must not conflate local-network permissions for separately built apps");
		} finally {
			try (var paths = Files.walk(work)) {
				for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		}
	}

	private static void checkToolDirectoryPropagation() {
		String executableName = HostPlatform.current() == HostPlatform.WINDOWS ? "java.exe" : "java";
		Path executable = Path.of(System.getProperty("java.home"), "bin", executableName).toAbsolutePath();
		ProcessBuilder builder = new ProcessBuilder(executable.toString(), "-version");
		builder.environment().put("PATH", "");
		NativeBuildService.configureProcessEnvironment(builder, builder.command());
		String[] pathEntries = builder.environment().get("PATH")
				.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator));
		check(java.util.Arrays.asList(pathEntries).contains(executable.getParent().toString()),
				"absolute command directories must be propagated for companion executables");
	}

	private static void checkBuildProfilePersistence() {
		BuildSettings packaging = new BuildSettings("3.2.1", "com.example.first", "Example Co", "First graph", "-Xmx1g",
				BuildSettings.stableUpgradeUuid("com.example.first"), true, false);
		BuildProfile profile = new BuildProfile("First App", "/tmp/first-icon.png",
				EnumSet.of(BuildTarget.JAR, BuildTarget.MACOS), true, packaging);
		JSONObject document = new JSONObject().put("nodes", new JSONArray());
		profile.writeToDocument(document);

		BuildProfile loaded = BuildProfile.fromDocument(new JSONObject(document.toString()));
		check("First App".equals(loaded.appName()), "app name must round-trip through the .neu document");
		check("/tmp/first-icon.png".equals(loaded.iconPath()), "icon path must round-trip through the .neu document");
		check(loaded.targets().equals(EnumSet.of(BuildTarget.JAR, BuildTarget.MACOS)),
				"target selections must round-trip through the .neu document");
		check("Example Co".equals(loaded.settings().vendor()),
				"advanced packaging settings must round-trip through the .neu document");
		check(profile.fingerprint() == loaded.fingerprint(),
				"a serialized build profile must retain the same dirty-state fingerprint");
		check(Graph.fromJSON(document).getNodeList().isEmpty(),
				"Neu build metadata must not interfere with the graph parser");

		NeuGraph first = new NeuGraph();
		first.setBuildProfile(profile);
		check(first.isUnsaved(), "changing a per-file build profile must mark that graph unsaved");
		first.markSaved();
		check(!first.isUnsaved(), "saving a graph must include its build-profile baseline");

		NeuGraph reopened = new NeuGraph();
		reopened.loadDocument(first.toDocumentJSON());
		reopened.markSaved();
		check("First App".equals(reopened.getBuildProfile().appName()),
				"opening a .neu document must restore its build-window fields");
		BuildSettings changed = reopened.getBuildProfile().settings();
		changed.setVendor("Second Co");
		reopened.setBuildProfile(reopened.getBuildProfile().withSettings(changed));
		check("Example Co".equals(first.getBuildProfile().settings().vendor()),
				"build profiles from separate .neu graphs must remain independent");

		BuildProfile legacy = BuildProfile.fromDocument(new JSONObject().put("nodes", new JSONArray()));
		check(!legacy.targetsConfigured() && legacy.appName().isBlank(),
				"legacy .neu documents must receive non-persisted build defaults");
	}

	private static void checkPortableIconConversion() throws Exception {
		Path work = Files.createTempDirectory("neu-icon-conversion-");
		try {
			BufferedImage source = new BufferedImage(640, 320, BufferedImage.TYPE_INT_RGB);
			Graphics2D graphics = source.createGraphics();
			try {
				graphics.setColor(new Color(0x2266CC));
				graphics.fillRect(0, 0, source.getWidth(), source.getHeight());
				graphics.setColor(Color.WHITE);
				graphics.fillOval(220, 60, 200, 200);
			} finally {
				graphics.dispose();
			}
			Path png = work.resolve("source.png");
			Path jpeg = work.resolve("source.jpeg");
			ImageIO.write(source, "png", png.toFile());
			ImageIO.write(source, "jpeg", jpeg.toFile());

			Path icns = NativeBuildService.prepareIcon(jpeg, HostPlatform.MACOS, work, "Portable-Jpeg");
			check(icns.getFileName().toString().endsWith(".icns"), "JPEG icons must convert to ICNS on macOS");
			byte[] icnsBytes = Files.readAllBytes(icns);
			check(icnsBytes.length > 8 && "icns".equals(new String(icnsBytes, 0, 4, StandardCharsets.US_ASCII)),
					"converted macOS icons must be real ICNS containers");

			Path ico = NativeBuildService.prepareIcon(png, HostPlatform.WINDOWS, work, "Portable-Png");
			byte[] icoBytes = Files.readAllBytes(ico);
			int icoEntries = (icoBytes[4] & 0xff) | ((icoBytes[5] & 0xff) << 8);
			check(ico.getFileName().toString().endsWith(".ico") && icoEntries == 6,
					"PNG icons must convert to a multi-resolution Windows ICO");

			Path linux = NativeBuildService.prepareIcon(jpeg, HostPlatform.LINUX, work, "Portable-Linux");
			BufferedImage linuxImage = ImageIO.read(linux.toFile());
			check(linux.getFileName().toString().endsWith(".png") && linuxImage.getWidth() == 512
					&& linuxImage.getHeight() == 512, "JPEG icons must convert to a 512px Linux PNG");

			Path executableJar = work.resolve("Portable-Jar.jar");
			GraphRuntimeJarBuilder.build(new Graph().toJSON().toString(), executableJar);
			BuildRequest jarRequest = new BuildRequest("Portable Jar", jpeg, EnumSet.of(BuildTarget.JAR),
					BuildSettings.defaults());
			NativeBuildService.packageJar(executableJar, work, jarRequest, null);
			try (JarFile packaged = new JarFile(executableJar.toFile())) {
				check(packaged.getEntry("icon.png") != null, "the executable JAR must contain its runtime icon");
				BufferedImage embedded = ImageIO.read(packaged.getInputStream(packaged.getEntry("icon.png")));
				check(embedded != null && embedded.getWidth() == 512 && embedded.getHeight() == 512,
						"the selected image must be embedded as icon.png inside the executable JAR");
				Color center = new Color(embedded.getRGB(256, 256), true);
				check(center.getRed() > 230 && center.getGreen() > 230 && center.getBlue() > 230,
						"the embedded runtime icon must come from the selected image");
			}
		} finally {
			try (var paths = Files.walk(work)) {
				for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		}
	}

	private static EnumSet<BuildTarget> visible(HostPlatform host) {
		Map<BuildTarget, TargetAvailability> targets = new EnumMap<>(BuildTarget.class);
		for (BuildTarget target : BuildTarget.values()) {
			targets.put(target, new TargetAvailability(true, ""));
		}
		return EnumSet.copyOf(new Capabilities(host, null, targets).visibleTargets());
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
