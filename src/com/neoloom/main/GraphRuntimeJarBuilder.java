package com.neoloom.main;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.json.JSONObject;

import com.formdev.flatlaf.FlatLaf;
import com.loom.NeuDistribution;
import com.loom.ProjectResources;
import com.neoloom.runtime.GraphAppLauncher;

/**
 * Assembles the runnable JAR of a built graph application from Neu's own
 * runtime classpath: the {@link GraphAppLauncher}, Loom-Runtime, JInteractive,
 * the libraries graphs rely on, and the graph itself as {@code app.neu}.
 *
 * <p>
 * Every library is flattened into one JAR, so the result runs with
 * {@code java -jar} and is a valid {@code --main-jar} for jpackage.
 */
public final class GraphRuntimeJarBuilder {
	/**
	 * Third-party artifacts bundled into graph applications, matched by Maven
	 * artifact ID. Neu's heavier editor-only dependencies (JavaCV, Selenium,
	 * JCEF…) are intentionally left out to keep apps small.
	 */
	static final Set<String> RUNTIME_LIBRARIES = Set.of("json", "flatlaf", "groovy", "groovy-json", "jsoup",
			"classgraph", "jiconfont", "jiconfont-swing",
			"jiconfont-font_awesome", "commonmark", "lwjgl", "lwjgl-glfw", "lwjgl-sdl",
			"lwjgl-opengl", "lwjgl-vulkan", "lwjgl-jawt");

	/** NativeBuildService adds the author's icon separately. Editor artwork stays in the editor. */
	static final List<String> RUNTIME_RESOURCES = List.of("GeistMono-Medium.ttf", "spacemono.ttf", "OFL.txt",
			"version.properties", "META-INF/neu/LICENSE", "META-INF/neu/TRADEMARK.md");

	private static final String LAUNCHER_PACKAGE = GraphAppLauncher.class.getPackageName().replace('.', '/') + "/";
	/** {@code artifact-1.2.3[-classifier].jar} → {@code artifact}. */
	private static final Pattern ARTIFACT_NAME = Pattern.compile("^(.+?)-\\d[^-]*(?:-.*)?\\.jar$");

	private GraphRuntimeJarBuilder() {
	}

	/**
	 * Writes a runnable JAR that executes {@code graphContent} to
	 * {@code outputJar}, replacing any existing file only once the new JAR is
	 * complete.
	 */
	public static void build(String graphContent, Path outputJar) throws IOException {
		build(graphContent, outputJar, null);
	}

	/**
	 * As {@link #build(String, Path)}, also packing the files of
	 * {@code resourcesFolder} (a project's {@code res/}) so the graph reaches
	 * them as {@code res/<file>} when the JAR runs. Null or missing means none.
	 */
	public static void build(String graphContent, Path outputJar, Path resourcesFolder) throws IOException {
		build(graphContent, outputJar, resourcesFolder, ModelBuildOptions.ASK, Set.of(), null, ignored -> {});
	}

	public static void build(String graphContent, Path outputJar, Path resourcesFolder, ModelBuildOptions options,
			Set<NativeBuildService.BuildTarget> targets, com.loom.modelmodules.ModelTrust.Reviewer reviewer,
			java.util.function.Consumer<String> progress) throws IOException {
		if (graphContent == null || graphContent.isBlank()) {
			throw new IOException("The graph to build is empty");
		}
		try {
			new JSONObject(graphContent);
		} catch (Exception e) {
			throw new IOException("The graph to build is not valid JSON: " + e.getMessage(), e);
		}
		Path target = outputJar.toAbsolutePath().normalize();
		Files.createDirectories(target.getParent());
		Path partial = Files.createTempFile(target.getParent(), "neu-build-", ".partial");
		try {
			try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(partial), manifest())) {
				Writer writer = new Writer(jar);
				new ModelAppBuilder(jar, progress).write(graphContent, options, targets, reviewer);
				writer.writeResources(resourcesFolder);
				writer.writeAll(graphContent);
			}
			Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(partial);
		}
	}

	private static Manifest manifest() {
		Manifest manifest = new Manifest();
		Attributes attributes = manifest.getMainAttributes();
		attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
		attributes.put(Attributes.Name.MAIN_CLASS, GraphAppLauncher.class.getName());
		// Flattened libraries such as FlatLaf keep their versioned classes.
		attributes.put(Attributes.Name.MULTI_RELEASE, "true");
		attributes.putValue("Created-By", NeuDistribution.NAME);
		attributes.putValue("Add-Exports", "java.desktop/com.apple.eawt.event");
		return manifest;
	}

	/** Find dependencies in both the IDE classpath and the executable JAR's manifest. */
	static List<Path> runtimeClasspath() throws IOException {
		Set<Path> roots = new LinkedHashSet<>();
		roots.add(codeSource(JSONObject.class));
		roots.add(codeSource(FlatLaf.class));
		for (String entry : System.getProperty("java.class.path", "").split(Pattern.quote(File.pathSeparator))) {
			if (!entry.isBlank()) {
				addRuntimeLibrary(roots, Path.of(entry).toAbsolutePath().normalize());
			}
		}
		Path desktop = codeSource(GraphRuntimeJarBuilder.class);
		if (Files.isRegularFile(desktop)) {
			try (JarFile jar = new JarFile(desktop.toFile())) {
				Manifest manifest = jar.getManifest();
				String libraries = manifest == null ? null : manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
				if (libraries != null) {
					for (String entry : libraries.split(" +")) {
						addRuntimeLibrary(roots, Path.of(desktop.toUri().resolve(entry)));
					}
				}
			}
		}
		return new ArrayList<>(roots);
	}

	private static void addRuntimeLibrary(Set<Path> roots, Path path) {
		String artifact = artifactName(path);
		if (artifact != null && RUNTIME_LIBRARIES.contains(artifact) && Files.isRegularFile(path)) {
			roots.add(path);
		}
	}

	/** Maven artifact ID of a dependency JAR, or {@code null} for unversioned names. */
	static String artifactName(Path jar) {
		Matcher matcher = ARTIFACT_NAME.matcher(jar.getFileName().toString());
		return matcher.matches() ? matcher.group(1) : null;
	}

	private static Path codeSource(Class<?> type) throws IOException {
		CodeSource source = type.getProtectionDomain().getCodeSource();
		if (source == null || source.getLocation() == null) {
			throw new IOException("Cannot locate the classpath entry providing " + type.getName());
		}
		try {
			return Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
		} catch (URISyntaxException | IllegalArgumentException e) {
			throw new IOException("Cannot locate the classpath entry providing " + type.getName(), e);
		}
	}

	/** Streams entries into the output JAR; the first copy of a path wins, like classpath lookup. */
	private static final class Writer {
		private final JarOutputStream jar;
		private final Set<String> written = new HashSet<>();
		/** Service registrations are merged across libraries instead of shadowing one another. */
		private final Map<String, Set<String>> services = new LinkedHashMap<>();

		Writer(JarOutputStream jar) {
			this.jar = jar;
		}

		/**
		 * Packs {@code folder} under {@link ProjectResources#JAR_PREFIX} with an
		 * index: a content hash line, then one relative path per line (folders end
		 * in '/'), which the launcher unpacks from.
		 */
		void writeResources(Path folder) throws IOException {
			if (folder != null && Files.isSymbolicLink(folder)) {
				throw new IOException("The project resource directory cannot be a symbolic link: " + folder);
			}
			if (folder == null || !Files.isDirectory(folder)) {
				return;
			}
			List<Path> paths;
			try (Stream<Path> walk = Files.walk(folder)) {
				paths = walk.filter(path -> !path.equals(folder)).sorted().toList();
			}
			java.security.MessageDigest digest;
			try {
				digest = java.security.MessageDigest.getInstance("SHA-256");
			} catch (java.security.NoSuchAlgorithmException e) {
				throw new IOException(e);
			}
			List<String> index = new ArrayList<>();
			for (Path path : paths) {
				if (Files.isSymbolicLink(path)) {
					throw new IOException("Cannot package a symbolic link as a project resource: " + path);
				}
				String name = folder.relativize(path).toString().replace(File.separatorChar, '/');
				if (name.contains("\n") || name.contains("\r") || name.contains("\\")) {
					throw new IOException("Cannot represent resource name in the graph archive: " + name);
				}
				String leaf = path.getFileName().toString();
				if (leaf.equals(".gitkeep") || leaf.equals(".DS_Store") || leaf.equals("Thumbs.db")) {
					continue;
				}
				if (Files.isDirectory(path)) {
					index.add(name + "/");
					continue;
				}
				byte[] content = Files.readAllBytes(path);
				digest.update(name.getBytes(StandardCharsets.UTF_8));
				digest.update((byte) 0);
				digest.update(content);
				write(ProjectResources.JAR_PREFIX + name, content);
				index.add(name);
			}
			if (index.isEmpty()) {
				return;
			}
			String hash = java.util.HexFormat.of().formatHex(digest.digest()).substring(0, 16);
			write(ProjectResources.JAR_INDEX,
					(hash + "\n" + String.join("\n", index) + "\n").getBytes(StandardCharsets.UTF_8));
		}

		void writeAll(String graphContent) throws IOException {
			write(GraphAppLauncher.GRAPH_RESOURCE, graphContent.getBytes(StandardCharsets.UTF_8));
			copyRuntime();
			for (String resource : RUNTIME_RESOURCES) {
				try (InputStream in = GraphRuntimeJarBuilder.class.getResourceAsStream("/" + resource)) {
					if (in == null) {
						throw new IOException("Neu runtime resource is missing from the classpath: " + resource);
					}
					write(resource, in.readAllBytes());
				}
			}
			for (Path root : runtimeClasspath()) {
				copyRoot(root, false);
			}
			for (Map.Entry<String, Set<String>> service : services.entrySet()) {
				write(service.getKey(), (String.join("\n", service.getValue()) + "\n").getBytes(StandardCharsets.UTF_8));
			}
		}

		private void copyRuntime() throws IOException {
			// All three projects now share one classpath root. Keep the editor and its data out of user apps.
			copyRoot(codeSource(GraphAppLauncher.class), true);
			if (!written.contains(LAUNCHER_PACKAGE + GraphAppLauncher.class.getSimpleName() + ".class")) {
				throw new IOException("Compiled graph launcher classes were not found");
			}
		}

		/** Copies a JAR or class directory, filtering the shared Neu root to runtime packages. */
		private void copyRoot(Path root, boolean runtimeOnly) throws IOException {
			if (Files.isDirectory(root)) {
				try (Stream<Path> paths = Files.walk(root)) {
					for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
						String name = root.relativize(path).toString().replace(File.separatorChar, '/');
						if (accepts(name, runtimeOnly)) {
							try (InputStream in = Files.newInputStream(path)) {
								copy(name, in);
							}
						}
					}
				}
				return;
			}
			try (JarFile source = new JarFile(root.toFile(), false)) {
				Enumeration<JarEntry> entries = source.entries();
				while (entries.hasMoreElements()) {
					JarEntry entry = entries.nextElement();
					if (!entry.isDirectory() && accepts(entry.getName(), runtimeOnly)) {
						try (InputStream in = source.getInputStream(entry)) {
							String name = entry.getName();
							// Several libraries use the same notice paths. Keep each library's text.
							if (name.startsWith("META-INF/LICENSE") || name.startsWith("META-INF/NOTICE")) {
								name = "META-INF/licenses/" + root.getFileName() + "/" + name.substring("META-INF/".length());
							}
							copy(name, in);
						}
					}
				}
			}
		}

		private static boolean accepts(String name, boolean runtimeOnly) {
			if (runtimeOnly && !(name.startsWith(LAUNCHER_PACKAGE) || name.startsWith("com/loom/")
					|| name.startsWith("com/jinteractive/"))) {
				return false;
			}
			String upper = name.toUpperCase(Locale.ROOT);
			// Nothing can load a nested JAR from the flattened runtime.
			if (name.endsWith("module-info.class") || upper.endsWith(".JAR") || upper.equals("META-INF/MANIFEST.MF")
					|| upper.equals("META-INF/INDEX.LIST")) {
				return false;
			}
			// Signatures of the original libraries are invalid in the merged JAR.
			return !(upper.startsWith("META-INF/") && upper.indexOf('/', "META-INF/".length()) < 0
					&& (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA")
							|| upper.endsWith(".EC")));
		}

		private void copy(String name, InputStream in) throws IOException {
			if (name.startsWith("META-INF/services/") && name.indexOf('/', "META-INF/services/".length()) < 0) {
				Set<String> providers = services.computeIfAbsent(name, key -> new LinkedHashSet<>());
				for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
					String provider = line.replaceFirst("#.*", "").strip();
					if (!provider.isEmpty()) {
						providers.add(provider);
					}
				}
				return;
			}
			if (written.contains(name)) {
				return;
			}
			write(name, in.readAllBytes());
		}

		private void write(String name, byte[] content) throws IOException {
			if (!written.add(name)) {
				return;
			}
			addParentDirectories(name);
			jar.putNextEntry(new JarEntry(name));
			jar.write(content);
			jar.closeEntry();
		}

		/** Directory entries let package scanners resolve resources such as {@code com/loom/graph/nodes/}. */
		private void addParentDirectories(String name) throws IOException {
			int slash = name.indexOf('/');
			while (slash >= 0) {
				String directory = name.substring(0, slash + 1);
				if (written.add(directory)) {
					jar.putNextEntry(new JarEntry(directory));
					jar.closeEntry();
				}
				slash = name.indexOf('/', slash + 1);
			}
		}
	}
}
