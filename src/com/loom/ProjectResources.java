package com.loom;

import com.jinteractive.main.FileTrees;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.loom.graph.Attribute;

/**
 * A project's {@code res/} folder: logos, documents, audio and other static
 * files a graph uses, written in graphs as {@code res/<file>}.
 * <p>
 * Where {@code res/} really is depends on how the graph runs:
 * <ul>
 * <li>In the editor, the open project's folder ({@link #setRoot}).</li>
 * <li>In a container, {@code $NEU_PROJECT_ROOT/res}, the copy baked into the
 * image.</li>
 * <li>In a built JAR or native app, the files packed into the JAR under
 * {@value #JAR_PREFIX}, unpacked once to a cache folder ({@link #extractFromClasspath})
 * so nodes that need real files and folders (listing a directory, handing a
 * path to ffmpeg) work unchanged.</li>
 * </ul>
 * Nodes do not need to know about any of this: when a node reads one of its own
 * path inputs (a {@code File}/{@code Path} input, or a text input named like
 * {@code filePath}, {@code directory}, {@code folderPath}...) whose value starts
 * with {@code res/}, {@link Attribute} hands it the resolved location instead.
 * Text inputs with other names are left alone, so a label reading "res/logo.png"
 * stays as written.
 */
public final class ProjectResources {

	/** The folder name, also the prefix used in graphs. */
	public static final String DIR = "res";
	/** Where built JARs carry the resources. */
	public static final String JAR_PREFIX = "neu-res/";
	/** JAR entry listing every packed resource, one path per line, after a content hash line. */
	public static final String JAR_INDEX = "neu-res.index";
	/** System property overriding the resources folder, e.g. for tests or custom launchers. */
	public static final String ROOT_PROPERTY = "neu.resources";

	private static final Pattern PATH_LABEL = Pattern.compile(
			"(?i).*(path|file|dir|folder|location).*");

	private static volatile Path root;
	private static volatile boolean environmentChecked;
	/**
	 * A folder for one run, overriding {@link #root}: a graph from a project that
	 * is not open in the editor still finds its own {@code res/}. Inherited, so the
	 * threads the graph starts for its nodes see it too.
	 */
	private static final InheritableThreadLocal<Path> scopedRoot = new InheritableThreadLocal<>();

	private ProjectResources() {
	}

	/** Points {@code res/} at {@code resourcesFolder}; null clears it (no project open). */
	public static void setRoot(Path resourcesFolder) {
		root = resourcesFolder == null ? null : resourcesFolder.toAbsolutePath().normalize();
		environmentChecked = true;
	}

	/**
	 * Runs {@code task} with {@code res/} pointing at {@code resourcesFolder} on
	 * this thread and every thread it starts, whatever project the editor has
	 * open. A null folder leaves the usual resolution in place.
	 */
	public static void runWithRoot(Path resourcesFolder, Runnable task) {
		if (resourcesFolder == null) {
			task.run();
			return;
		}
		Path previous = scopedRoot.get();
		scopedRoot.set(resourcesFolder.toAbsolutePath().normalize());
		try {
			task.run();
		} finally {
			if (previous == null) {
				scopedRoot.remove();
			} else {
				scopedRoot.set(previous);
			}
		}
	}

	/**
	 * The folder set by {@link #runWithRoot} for the current run, or null. Code
	 * that calls back into a graph later from a thread the run did not start (a
	 * render loop, a GPU worker) captures this while the graph runs and hands it
	 * back to {@link #runWithRoot} around each callback.
	 */
	public static Path scopedRoot() {
		return scopedRoot.get();
	}

	/**
	 * The folder {@code res/} paths resolve to, or null when there is none. When
	 * nothing was set it falls back to {@value #ROOT_PROPERTY}, then to
	 * {@code $NEU_PROJECT_ROOT/res}.
	 */
	public static Path root() {
		Path scoped = scopedRoot.get();
		if (scoped != null) {
			return scoped;
		}
		Path current = root;
		if (current != null || environmentChecked) {
			return current;
		}
		synchronized (ProjectResources.class) {
			if (!environmentChecked) {
				root = fromEnvironment();
				environmentChecked = true;
			}
			return root;
		}
	}

	private static Path fromEnvironment() {
		String property = System.getProperty(ROOT_PROPERTY);
		if (property != null && !property.isBlank()) {
			return Path.of(property).toAbsolutePath().normalize();
		}
		String projectRoot = System.getenv("NEU_PROJECT_ROOT");
		if (projectRoot != null && !projectRoot.isBlank()) {
			Path res = Path.of(projectRoot, DIR);
			if (Files.isDirectory(res)) {
				return res.toAbsolutePath().normalize();
			}
		}
		return null;
	}

	/** True for {@code res}, {@code res/...}, {@code ./res/...} and the backslash forms. */
	public static boolean isResourcePath(String path) {
		return relativePart(path) != null;
	}

	/**
	 * The absolute form of a {@code res/...} path, or {@code path} unchanged when
	 * it is not one or no resources folder is known.
	 */
	public static String resolve(String path) {
		Path resolved = resolvePath(path);
		return resolved == null ? path : resolved.toString();
	}

	/** {@link #resolve} as a File. */
	public static File file(String path) {
		return new File(resolve(path));
	}

	/** The resolved location of a {@code res/...} path, or null when it is not one or there is no folder. */
	public static Path resolvePath(String path) {
		String rest = relativePart(path);
		Path base = rest == null ? null : root();
		if (base == null) {
			return null;
		}
		try {
			Path resolved = base.resolve(rest).normalize();
			// "res/../secrets" must not climb out of the resources folder.
			return resolved.startsWith(base) ? resolved : null;
		} catch (InvalidPathException e) {
			return null;
		}
	}

	/** The part after {@code res/} ("" for the folder itself), or null for other paths. */
	private static String relativePart(String path) {
		if (path == null) {
			return null;
		}
		String clean = path.strip().replace('\\', '/');
		while (clean.startsWith("./")) {
			clean = clean.substring(2);
		}
		if (clean.equals(DIR)) {
			return "";
		}
		if (clean.startsWith(DIR + "/") && clean.indexOf('\n') < 0) {
			return clean.substring(DIR.length() + 1);
		}
		return null;
	}

	/**
	 * Called by {@link Attribute#getValue()} for input values: rewrites
	 * {@code res/...} for path inputs, returns anything else untouched.
	 */
	public static Object resolveInput(Attribute attribute, Object value) {
		if (value == null || root() == null) {
			return value;
		}
		if (value instanceof String text) {
			if (!isPathInput(attribute)) {
				return value;
			}
			Path resolved = resolvePath(text);
			return resolved == null ? value : resolved.toString();
		}
		if (value instanceof File file && !file.isAbsolute()) {
			Path resolved = resolvePath(file.getPath());
			return resolved == null ? value : resolved.toFile();
		}
		if (value instanceof Path path && !path.isAbsolute()) {
			Path resolved = resolvePath(path.toString());
			return resolved == null ? value : resolved;
		}
		return value;
	}

	private static boolean isPathInput(Attribute attribute) {
		Class<?> type = attribute.getType();
		if (File.class.isAssignableFrom(type) || Path.class.isAssignableFrom(type)) {
			return true;
		}
		String label = attribute.label == null ? "" : attribute.label;
		return PATH_LABEL.matcher(label).matches() && !label.toLowerCase(Locale.ROOT).contains("extension");
	}

	// Built applications

	/**
	 * Unpacks the resources packed into the running JAR to a cache folder and
	 * points {@code res/} there. Does nothing when the JAR carries none, or when a
	 * folder is already known (a container's project copy wins). The folder is
	 * named after the content hash, so an updated app gets fresh files while an
	 * unchanged one reuses what it unpacked before.
	 *
	 * @return the folder in use, or null
	 */
	public static Path extractFromClasspath(ClassLoader loader, Path cacheParent) throws IOException {
		Path existing = root();
		if (existing != null) {
			return existing;
		}
		List<String> entries = new ArrayList<>();
		String hash;
		try (InputStream index = loader.getResourceAsStream(JAR_INDEX)) {
			if (index == null) {
				return null;
			}
			String[] lines = new String(index.readAllBytes(), StandardCharsets.UTF_8).split("\\R");
			hash = lines.length == 0 ? "" : lines[0].strip();
			for (int i = 1; i < lines.length; i++) {
				if (!lines[i].isBlank()) {
					entries.add(lines[i].strip());
				}
			}
		}
		Path folder = FileTrees.resolveChild(cacheParent.toAbsolutePath().normalize(),
				"res-" + (hash.isEmpty() ? "unversioned" : hash));
		if (!folder.getParent().equals(cacheParent.toAbsolutePath().normalize())) {
			throw new IOException("Invalid resource cache name");
		}
		Path complete = FileTrees.resolveChild(folder, ".complete");
		if (!Files.isRegularFile(complete)) {
			Files.createDirectories(folder);
			for (String entry : entries) {
				String relative = entry.endsWith("/") ? entry.substring(0, entry.length() - 1) : entry;
				Path target = FileTrees.resolveChild(folder, relative);
				if (entry.endsWith("/")) {
					Files.createDirectories(target);
					continue;
				}
				try (InputStream in = loader.getResourceAsStream(JAR_PREFIX + entry)) {
					if (in == null) {
						throw new IOException("Missing packaged resource: " + entry);
					}
					Files.createDirectories(target.getParent());
					Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
				}
			}
			Files.writeString(complete, hash, StandardCharsets.UTF_8);
		}
		setRoot(folder);
		return folder;
	}
}
