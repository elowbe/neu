package com.neoloom.project;

import com.jinteractive.main.FileTrees;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Other projects used as dependencies. A project lists them in
 * {@code project.json}; adding one copies the dependency's <em>public</em>
 * files into {@code lib/<name>/}, where graphs use them like standard-library
 * modules ({@code createmodule "lib/<name>/ui/button.neu"}). Like the standard
 * library, the copies keep the project self-contained: it builds anywhere and
 * versions what it depends on in git. Syncing re-copies them when the
 * dependency changed.
 * <p>
 * Files are private by default. A project marks files or whole folders public
 * ({@link NeuProject#setPublic}); only those are copied. A public file keeps its
 * path in the dependency, minus a leading {@code src/}: {@code src/ui/button.neu}
 * arrives as {@code lib/<name>/ui/button.neu}, {@code res/logo.png} as
 * {@code lib/<name>/res/logo.png}.
 */
public final class ProjectDependencies {
	/** Top-level paths that can never be public: build output, copies of others' files, settings, git. */
	private static final Set<String> NEVER_PUBLIC = Set.of(NeuProject.BIN_DIR, NeuProject.LIB_DIR,
			NeuProject.CONFIG_FILE, ".git", ".gitignore");
	private static final Set<String> HIDDEN = Set.of(".git", ".DS_Store", "Thumbs.db", ".gitkeep");
	private static final int MAX_FILES = 2000;

	/** One dependency as seen from the project that uses it. */
	public record Dependency(String name, String path, File root, boolean found, String projectName,
			List<String> publicFiles, int copiedFiles, boolean outdated) {
		/** Where the copies live in the using project. */
		public File libFolder(NeuProject project) {
			return new File(project.libDir(), name);
		}

		public String displayName() {
			return projectName == null || projectName.isBlank() ? name : projectName;
		}
	}

	private ProjectDependencies() {
	}

	// Publicity

	/**
	 * Why {@code relativePath} cannot be made public, or null when it can. The
	 * project root, bin/, lib/ (copies of other projects' files), project.json
	 * and git files stay private.
	 */
	public static String publicityBlockedReason(NeuProject project, String relativePath) {
		String path = relativePath == null ? "" : relativePath.replace('\\', '/');
		if (path.isEmpty() || path.startsWith("/") || path.contains(":")) {
			return "Only files inside the project can be public.";
		}
		try {
			FileTrees.resolveChild(project.root().toPath(), path);
		} catch (IOException e) {
			return e.getMessage();
		}
		String top = path.split("/")[0];
		if (NEVER_PUBLIC.contains(top)) {
			return top + (top.contains(".") ? " stays private." : "/ stays private.");
		}
		return null;
	}

	/** Marks {@code file} public or private in its project and saves project.json. */
	public static void setPublic(NeuProject project, File file, boolean isPublic) throws IOException {
		String rel = project.relativize(file);
		if (isPublic) {
			String blocked = publicityBlockedReason(project, rel);
			if (blocked != null) {
				throw new IOException(blocked);
			}
		}
		project.setPublic(rel, isPublic);
		project.save();
	}

	/**
	 * Every public file of {@code project}, project-relative, sorted. Public
	 * folders contribute everything inside them, hidden files aside.
	 */
	public static List<String> publicFiles(NeuProject project) {
		Map<String, Boolean> files = new TreeMap<>();
		Path root = project.root().toPath().toAbsolutePath().normalize();
		for (String marked : project.publicPaths()) {
			if (publicityBlockedReason(project, marked) != null) {
				continue;
			}
			File target = new File(project.root(), marked);
			if (target.isFile()) {
				files.put(marked, true);
			} else if (target.isDirectory()) {
				collect(target, root, files);
			}
			if (files.size() > MAX_FILES) {
				break;
			}
		}
		return List.copyOf(files.keySet());
	}

	private static void collect(File dir, Path root, Map<String, Boolean> out) {
		File[] children = dir.listFiles();
		if (children == null) {
			return;
		}
		for (File child : children) {
			if (Files.isSymbolicLink(child.toPath()) || HIDDEN.contains(child.getName()) || child.getName().endsWith(".partial") || out.size() > MAX_FILES) {
				continue;
			}
			if (child.isDirectory()) {
				collect(child, root, out);
			} else {
				out.put(root.relativize(child.toPath().toAbsolutePath().normalize()).toString()
						.replace(File.separatorChar, '/'), true);
			}
		}
	}

	/** Where a public file of a dependency lands inside {@code lib/<name>/}. */
	public static String libPath(String publicFile) {
		return publicFile.startsWith(NeuProject.SRC_DIR + "/")
				? publicFile.substring(NeuProject.SRC_DIR.length() + 1)
				: publicFile;
	}

	// Dependencies

	/** The folder a dependency path from project.json points to. */
	public static File resolve(NeuProject project, String path) {
		File file = new File(path);
		if (!file.isAbsolute()) {
			file = new File(project.root(), path);
		}
		return file.toPath().toAbsolutePath().normalize().toFile();
	}

	/** Every dependency of {@code project}, in the order they were added. */
	public static List<Dependency> entries(NeuProject project) {
		List<Dependency> entries = new ArrayList<>();
		for (Map.Entry<String, String> dep : project.dependencies().entrySet()) {
			entries.add(describe(project, dep.getKey(), dep.getValue()));
		}
		return entries;
	}

	private static Dependency describe(NeuProject project, String name, String path) {
		File root = resolve(project, path);
		File local = new File(project.libDir(), name);
		int copied = countFiles(local);
		if (!NeuProject.isProject(root)) {
			return new Dependency(name, path, root, false, null, List.of(), copied, false);
		}
		try {
			NeuProject source = NeuProject.openReadOnly(root);
			List<String> publicFiles = publicFiles(source);
			return new Dependency(name, path, root, true, source.name(), publicFiles, copied,
					differs(source, publicFiles, local));
		} catch (IOException e) {
			return new Dependency(name, path, root, false, null, List.of(), copied, false);
		}
	}

	/**
	 * Adds the project in {@code dependencyRoot} as a dependency and copies its
	 * public files into {@code lib/<name>/}. Returns the new entry.
	 */
	public static Dependency add(NeuProject project, File dependencyRoot) throws IOException {
		File root = dependencyRoot.toPath().toAbsolutePath().normalize().toFile();
		if (!NeuProject.isProject(root)) {
			throw new IOException(root.getName() + " is not a Neu project (it has no project.json).");
		}
		if (root.equals(project.root().toPath().toAbsolutePath().normalize().toFile())) {
			throw new IOException("A project cannot depend on itself.");
		}
		for (Dependency existing : entries(project)) {
			if (existing.root().equals(root)) {
				throw new IOException(existing.displayName() + " is already a dependency.");
			}
		}
		NeuProject source = NeuProject.openReadOnly(root);
		String name = uniqueName(project, source.slug());
		localFolder(project, name);
		project.putDependency(name, storedPath(project, root));
		sync(project, name);
		project.save();
		Files.deleteIfExists(new File(project.libDir(), ".gitkeep").toPath());
		return describe(project, name, project.dependencies().get(name));
	}

	/** Removes a dependency and deletes its copies in lib/. Saves project.json. */
	public static void remove(NeuProject project, String name) throws IOException {
		if (!project.dependencies().containsKey(name)) {
			return;
		}
		FileTrees.delete(localFolder(project, name));
		project.removeDependency(name);
		project.save();
	}

	/** Points an existing dependency at a different folder (after the dependency moved) and syncs it. */
	public static void relocate(NeuProject project, String name, File newRoot) throws IOException {
		File root = newRoot.toPath().toAbsolutePath().normalize().toFile();
		if (!NeuProject.isProject(root)) {
			throw new IOException(root.getName() + " is not a Neu project (it has no project.json).");
		}
		localFolder(project, name);
		project.putDependency(name, storedPath(project, root));
		project.save();
		sync(project, name);
	}

	/**
	 * Replaces {@code lib/<name>/} with the dependency's current public files.
	 * Leaves the old copies in place when the dependency cannot be found.
	 */
	public static void sync(NeuProject project, String name) throws IOException {
		String path = project.dependencies().get(name);
		if (path == null) {
			throw new IOException("'" + name + "' is not a dependency of " + project.name() + ".");
		}
		File root = resolve(project, path);
		if (!NeuProject.isProject(root)) {
			throw new IOException("The dependency " + name + " is not at " + root + " anymore.");
		}
		NeuProject source = NeuProject.openReadOnly(root);
		Path target = localFolder(project, name);
		Files.createDirectories(target.getParent());
		Path staging = Files.createTempDirectory(target.getParent(), ".neu-sync-");
		try {
			for (String file : publicFiles(source)) {
				Path destination = FileTrees.resolveChild(staging, libPath(file));
				Files.createDirectories(destination.getParent());
				Files.copy(FileTrees.resolveChild(root.toPath(), file), destination);
			}
			FileTrees.delete(target);
			Files.move(staging, target);
		} finally {
			FileTrees.delete(staging);
		}
	}

	/** Syncs every dependency that can be found. Returns the problems, one line each. */
	public static List<String> syncAll(NeuProject project) {
		List<String> problems = new ArrayList<>();
		for (String name : project.dependencies().keySet()) {
			try {
				sync(project, name);
			} catch (IOException e) {
				problems.add(e.getMessage());
			}
		}
		return problems;
	}

	/** Whether {@code file} is a copy belonging to one of {@code project}'s dependencies. */
	public static String dependencyOf(NeuProject project, File file) {
		if (!project.isInLib(file)) {
			return null;
		}
		String rest = project.relativize(file).substring(NeuProject.LIB_DIR.length() + 1);
		String first = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
		return project.dependencies().containsKey(first) ? first : null;
	}

	// Helpers

	private static String uniqueName(NeuProject project, String base) {
		String name = base;
		int n = 2;
		while (project.dependencies().containsKey(name) || new File(project.libDir(), name).exists()) {
			name = base + "-" + n++;
		}
		return name;
	}

	/** Relative to the project root when the dependency sits nearby, so the pair can move together. */
	private static String storedPath(NeuProject project, File root) {
		Path base = project.root().toPath().toAbsolutePath().normalize();
		Path target = root.toPath().toAbsolutePath().normalize();
		try {
			if (base.getRoot() != null && base.getRoot().equals(target.getRoot())) {
				return base.relativize(target).toString().replace(File.separatorChar, '/');
			}
		} catch (IllegalArgumentException e) {
			// Different drives on Windows
		}
		return target.toString();
	}

	private static boolean differs(NeuProject source, List<String> publicFiles, File local) {
		if (!local.isDirectory()) {
			return !publicFiles.isEmpty();
		}
		if (countFiles(local) != publicFiles.size()) {
			return true;
		}
		for (String file : publicFiles) {
			File copy = new File(local, libPath(file));
			File original = new File(source.root(), file);
			try {
				if (!copy.isFile() || copy.length() != original.length()
						|| Files.mismatch(copy.toPath(), original.toPath()) >= 0) {
					return true;
				}
			} catch (IOException e) {
				return true;
			}
		}
		return false;
	}

	private static int countFiles(File dir) {
		if (!dir.isDirectory()) {
			return 0;
		}
		try (Stream<Path> files = Files.walk(dir.toPath())) {
			return (int) files.filter(Files::isRegularFile)
					.filter(p -> !HIDDEN.contains(p.getFileName().toString())).count();
		} catch (IOException e) {
			return 0;
		}
	}

	/** A dependency name is one path component, even when read from a foreign project.json. */
	static Path localFolder(NeuProject project, String name) throws IOException {
		if (name.isBlank() || name.startsWith(".") || name.contains("/") || name.contains("\\")) {
			throw new IOException("Invalid dependency name: " + name);
		}
		return FileTrees.resolveChild(project.root().toPath(), NeuProject.LIB_DIR + "/" + name);
	}
}
