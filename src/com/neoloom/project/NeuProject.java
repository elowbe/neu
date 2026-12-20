package com.neoloom.project;

import com.jinteractive.main.FileTrees;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.main.BuildProfile;

/**
 * A Neu project: a folder with a fixed layout and a {@code project.json} that
 * holds every project-wide setting.
 *
 * <pre>
 * my-project/
 *   project.json     settings: name, version, entry point, libraries, build, container
 *   src/main.neu     the entry point that Run and Build start from
 *   lib/             standard library modules this project opted into, and in
 *                    lib/&lt;dependency&gt;/ the public files of projects it depends on
 *   res/             static resources (logos, documents, audio...), used in graphs as res/&lt;file&gt;
 *                    and packed into every build
 *   bin/             build output (ignored by git)
 * </pre>
 *
 * Instances are cheap snapshots of the folder; mutate through the setters and
 * call {@link #save()} to write {@code project.json} back.
 */
public final class NeuProject {
	public static final String CONFIG_FILE = "project.json";
	public static final String SRC_DIR = "src";
	public static final String LIB_DIR = "lib";
	public static final String BIN_DIR = "bin";
	/** Static resources. Same name as {@link com.loom.ProjectResources#DIR}, which resolves them at run time. */
	public static final String RES_DIR = com.loom.ProjectResources.DIR;
	public static final String DEFAULT_MAIN = SRC_DIR + "/main.neu";
	private static final int SCHEMA_VERSION = 1;

	private final File root;
	private String name;
	private String version;
	private String description;
	private String main;
	private final Set<String> libraries = new LinkedHashSet<>();
	/** Other projects this one uses: name -> path (relative to this project's root when possible). */
	private final java.util.Map<String, String> dependencies = new java.util.LinkedHashMap<>();
	/** Project-relative paths of files and folders other projects may use. Everything else is private. */
	private final Set<String> publicPaths = new java.util.TreeSet<>();
	private BuildProfile buildProfile;
	private ContainerSettings container;
	/** Keys written by newer versions or by hand, kept on save. */
	private JSONObject extra = new JSONObject();

	private NeuProject(File root) {
		this.root = root.getAbsoluteFile();
	}

	// Discovery

	/** True when {@code dir} holds a {@code project.json}. */
	public static boolean isProject(File dir) {
		return dir != null && new File(dir, CONFIG_FILE).isFile();
	}

	/** The closest folder at or above {@code file} that is a project, or null. */
	public static File findProjectRoot(File file) {
		File current = file == null ? null : file.getAbsoluteFile();
		if (current != null && current.isFile()) {
			current = current.getParentFile();
		}
		while (current != null) {
			if (isProject(current)) {
				return current;
			}
			current = current.getParentFile();
		}
		return null;
	}

	public static NeuProject open(File dir) throws IOException {
		if (!isProject(dir)) {
			throw new IOException("Not a Neu project (no project.json): " + dir);
		}
		NeuProject project = new NeuProject(dir);
		project.load();
		project.ensureLayout();
		return project;
	}

	/**
	 * Reads a project without adding missing layout pieces, for looking at
	 * another project (a dependency) without touching its folder.
	 */
	public static NeuProject openReadOnly(File dir) throws IOException {
		if (!isProject(dir)) {
			throw new IOException("Not a Neu project (no project.json): " + dir);
		}
		NeuProject project = new NeuProject(dir);
		project.load();
		return project;
	}

	/**
	 * Creates a project in {@code dir} (which may already exist, e.g. a cloned
	 * repository or a loose folder of graphs). Existing files are kept; only
	 * missing pieces of the layout are added.
	 */
	public static NeuProject create(File dir, String name) throws IOException {
		NeuProject project = new NeuProject(dir);
		Files.createDirectories(dir.toPath());
		if (isProject(dir)) {
			project.load();
		} else {
			project.name = name == null || name.isBlank() ? dir.getName() : name.trim();
			project.version = "1.0.0";
			project.description = "";
			project.main = DEFAULT_MAIN;
			project.buildProfile = BuildProfile.defaults();
			project.container = ContainerSettings.defaults();
		}
		project.ensureLayout();
		project.save();
		return project;
	}

	/** Adds whatever part of the standard layout is missing. Never overwrites. */
	public void ensureLayout() throws IOException {
		for (String directory : List.of(SRC_DIR, LIB_DIR, RES_DIR, BIN_DIR)) {
			Files.createDirectories(FileTrees.resolveChild(root.toPath(), directory));
		}
		File mainFile = FileTrees.resolveChild(root.toPath(), main).toFile();
		if (!mainFile.exists()) {
			Files.createDirectories(mainFile.getParentFile().toPath());
			Files.writeString(mainFile.toPath(), new JSONObject().put("nodes", new JSONArray()).toString(4),
					StandardCharsets.UTF_8);
		}
		File gitignore = FileTrees.resolveChild(root.toPath(), ".gitignore").toFile();
		if (!gitignore.exists()) {
			Files.writeString(gitignore.toPath(), String.join("\n", "# Neu build output", "bin/", "",
					"# OS clutter", ".DS_Store", "Thumbs.db", ""), StandardCharsets.UTF_8);
		}
		// Keep the empty folders in version control
		for (String folder : List.of(LIB_DIR, RES_DIR)) {
			File keep = new File(dir(folder), ".gitkeep");
			File[] contents = dir(folder).listFiles();
			if ((contents == null || contents.length == 0) && !keep.exists()) {
				Files.writeString(keep.toPath(), "", StandardCharsets.UTF_8);
			}
		}
	}

	// Persistence

	private void load() throws IOException {
		String text = Files.readString(FileTrees.resolveChild(root.toPath(), CONFIG_FILE), StandardCharsets.UTF_8);
		JSONObject json = text.isBlank() ? new JSONObject() : new JSONObject(text);
		name = json.optString("name", root.getName());
		version = json.optString("version", "1.0.0");
		description = json.optString("description", "");
		String entry = normalizeRelative(json.optString("main", DEFAULT_MAIN));
		if (entry.isBlank()) entry = DEFAULT_MAIN;
		FileTrees.resolveChild(root.toPath(), entry);
		main = entry;
		libraries.clear();
		JSONArray libs = json.optJSONArray("libraries");
		if (libs != null) {
			for (int i = 0; i < libs.length(); i++) {
				String lib = libs.optString(i, "").trim();
				if (StandardLibrary.isModuleName(lib)) {
					libraries.add(lib);
				}
			}
		}
		dependencies.clear();
		JSONArray deps = json.optJSONArray("dependencies");
		if (deps != null) {
			for (int i = 0; i < deps.length(); i++) {
				JSONObject dep = deps.optJSONObject(i);
				if (dep == null) {
					continue;
				}
				String depName = dep.optString("name", "").trim();
				String depPath = dep.optString("path", "").trim();
				if (!depName.isEmpty() && !depPath.isEmpty()) {
					ProjectDependencies.localFolder(this, depName);
					dependencies.put(depName, depPath);
				}
			}
		}
		publicPaths.clear();
		JSONArray pub = json.optJSONArray("public");
		if (pub != null) {
			for (int i = 0; i < pub.length(); i++) {
				String path = normalizeRelative(pub.optString(i, ""));
				if (!path.isEmpty()) {
					publicPaths.add(path);
				}
			}
		}
		buildProfile = BuildProfile.fromJSON(json.optJSONObject("build"));
		container = ContainerSettings.fromJSON(json.optJSONObject("container"));
		extra = new JSONObject(json.toString());
		for (String known : List.of("schema", "name", "version", "description", "main", "neu_version", "libraries",
				"dependencies", "public", "build", "container")) {
			extra.remove(known);
		}
	}

	public JSONObject toJSON() {
		JSONObject json = new JSONObject();
		json.put("schema", SCHEMA_VERSION);
		json.put("name", name);
		json.put("version", version);
		json.put("description", description);
		json.put("main", main);
		json.put("neu_version", com.neoloom.main.Neu.version);
		json.put("libraries", new JSONArray(new ArrayList<>(libraries)));
		JSONArray deps = new JSONArray();
		for (java.util.Map.Entry<String, String> dep : dependencies.entrySet()) {
			deps.put(new JSONObject().put("name", dep.getKey()).put("path", dep.getValue()));
		}
		json.put("dependencies", deps);
		json.put("public", new JSONArray(new ArrayList<>(publicPaths)));
		json.put("build", buildProfile.toJSON());
		json.put("container", container.toJSON());
		for (String key : extra.keySet()) {
			json.put(key, extra.get(key));
		}
		return json;
	}

	/** Writes {@code project.json} atomically. */
	public synchronized void save() throws IOException {
		Path target = configFile().toPath();
		Path partial = Files.createTempFile(root.toPath(), ".project-", ".partial");
		try {
			Files.writeString(partial, toJSON().toString(2) + "\n", StandardCharsets.UTF_8);
			try {
				Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (java.nio.file.AtomicMoveNotSupportedException e) {
				Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(partial);
		}
	}

	/** Re-reads {@code project.json}, e.g. after a checkout or pull changed it. */
	public synchronized void reload() throws IOException {
		if (isProject(root)) {
			load();
		}
	}

	// Paths

	public File root() {
		return root;
	}

	public File configFile() {
		return new File(root, CONFIG_FILE);
	}

	public File dir(String relative) {
		return new File(root, relative);
	}

	public File srcDir() {
		return dir(SRC_DIR);
	}

	public File libDir() {
		return dir(LIB_DIR);
	}

	public File resDir() {
		return dir(RES_DIR);
	}

	public File binDir() {
		return dir(BIN_DIR);
	}

	public File mainFile() {
		return new File(root, main);
	}

	/** True when {@code file} lives inside this project's folder. */
	public boolean contains(File file) {
		if (file == null) {
			return false;
		}
		Path path = file.toPath().toAbsolutePath().normalize();
		return path.startsWith(root.toPath().toAbsolutePath().normalize());
	}

	/** True for files in lib/, which hold standard-library copies that only the Standard Library section changes. */
	public boolean isInLib(File file) {
		return contains(file) && relativize(file).startsWith(LIB_DIR + "/");
	}

	/** True when {@code file} is this project's entry point. */
	public boolean isMain(File file) {
		return file != null && file.getAbsoluteFile().toPath().normalize()
				.equals(mainFile().getAbsoluteFile().toPath().normalize());
	}

	/** Project-relative path with forward slashes, or the absolute path when outside. */
	public String relativize(File file) {
		if (!contains(file)) {
			return file.getAbsolutePath();
		}
		Path rel = root.toPath().toAbsolutePath().normalize().relativize(file.toPath().toAbsolutePath().normalize());
		return rel.toString().replace(File.separatorChar, '/');
	}

	/** Every .neu file in src/ and lib/, the set Spotlight offers while this project is open. */
	public List<File> neuFiles() {
		List<File> files = new ArrayList<>();
		collectNeu(srcDir(), files);
		collectNeu(libDir(), files);
		return files;
	}

	private static void collectNeu(File dir, List<File> out) {
		if (Files.isSymbolicLink(dir.toPath())) return;
		File[] children = dir.listFiles();
		if (children == null) {
			return;
		}
		java.util.Arrays.sort(children);
		for (File child : children) {
			if (Files.isSymbolicLink(child.toPath())) continue;
			if (child.isDirectory()) {
				if (!child.getName().startsWith(".")) {
					collectNeu(child, out);
				}
			} else if (child.getName().toLowerCase(Locale.ROOT).endsWith(".neu")) {
				out.add(child);
			}
		}
	}

	private static String normalizeRelative(String path) {
		String result = path == null ? "" : path.trim().replace('\\', '/');
		while (result.startsWith("./")) {
			result = result.substring(2);
		}
		return result;
	}

	// Settings

	public String name() {
		return name;
	}

	public void setName(String name) {
		if (name != null && !name.isBlank()) {
			this.name = name.trim();
		}
	}

	public String version() {
		return version;
	}

	public void setVersion(String version) {
		this.version = version == null || version.isBlank() ? "1.0.0" : version.trim();
	}

	public String description() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description == null ? "" : description.trim();
	}

	public String main() {
		return main;
	}

	public void setMain(String relativePath) {
		String normalized = normalizeRelative(relativePath);
		if (!normalized.isBlank()) {
			try {
				FileTrees.resolveChild(root.toPath(), normalized);
			} catch (IOException e) {
				throw new IllegalArgumentException("Invalid project entry", e);
			}
			main = normalized;
		}
	}

	public Set<String> libraries() {
		return new LinkedHashSet<>(libraries);
	}

	void setLibraryEnabled(String fileName, boolean enabled) {
		if (enabled) {
			libraries.add(fileName);
		} else {
			libraries.remove(fileName);
		}
	}

	/** Dependency name -> path as written in project.json (relative to {@link #root()} when possible). */
	public java.util.Map<String, String> dependencies() {
		return new java.util.LinkedHashMap<>(dependencies);
	}

	void putDependency(String name, String path) {
		dependencies.put(name, path);
	}

	void removeDependency(String name) {
		dependencies.remove(name);
	}

	/** The paths marked public, project-relative with forward slashes. */
	public Set<String> publicPaths() {
		return new java.util.TreeSet<>(publicPaths);
	}

	/**
	 * Whether {@code relativePath} may be used by projects that depend on this
	 * one: it, or a folder above it, is marked public. Files default to private.
	 */
	public boolean isPublic(String relativePath) {
		String path = normalizeRelative(relativePath);
		while (!path.isEmpty()) {
			if (publicPaths.contains(path)) {
				return true;
			}
			int slash = path.lastIndexOf('/');
			path = slash < 0 ? "" : path.substring(0, slash);
		}
		return false;
	}

	/** Whether {@code file} is public itself or by a public folder above it. */
	public boolean isPublic(File file) {
		return contains(file) && isPublic(relativize(file));
	}

	/** Whether {@code relativePath} is marked public itself, not only through a folder above it. */
	public boolean isMarkedPublic(String relativePath) {
		return publicPaths.contains(normalizeRelative(relativePath));
	}

	/**
	 * Marks a file or folder public or private. Making something private also
	 * clears marks on anything inside it. Call {@link #save()} afterwards.
	 */
	public void setPublic(String relativePath, boolean isPublic) {
		String path = normalizeRelative(relativePath);
		if (path.isEmpty()) {
			return;
		}
		if (isPublic) {
			publicPaths.add(path);
		} else {
			publicPaths.removeIf(p -> p.equals(path) || p.startsWith(path + "/"));
		}
	}

	/**
	 * Keeps public marks with a file that moved: {@code fromRel} and anything
	 * under it now live at {@code toRel}. Returns whether anything changed.
	 */
	public boolean movePublic(String fromRel, String toRel) {
		String from = normalizeRelative(fromRel);
		String to = normalizeRelative(toRel);
		List<String> moved = new ArrayList<>();
		for (String p : publicPaths) {
			if (p.equals(from)) {
				moved.add(p);
			} else if (p.startsWith(from + "/")) {
				moved.add(p);
			}
		}
		if (moved.isEmpty()) {
			return false;
		}
		for (String p : moved) {
			publicPaths.remove(p);
			if (to != null && !to.isEmpty()) {
				publicPaths.add(to + p.substring(from.length()));
			}
		}
		return true;
	}

	public BuildProfile buildProfile() {
		return buildProfile.copy();
	}

	public void setBuildProfile(BuildProfile profile) {
		buildProfile = profile == null ? BuildProfile.defaults() : profile.copy();
	}

	public ContainerSettings container() {
		return container.copy();
	}

	public void setContainer(ContainerSettings settings) {
		container = settings == null ? ContainerSettings.defaults() : settings.copy();
	}

	/** Lowercase, dash-separated form of the name, safe for image names and file names. */
	public String slug() {
		String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
		return slug.isBlank() ? "neu-app" : slug;
	}

	@Override
	public String toString() {
		return name + " (" + root + ")";
	}
}
