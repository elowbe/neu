package com.neoloom.project;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.main.Submodules;

/**
 * Renames and moves inside a project as refactorings: the file or folder moves,
 * and everything in the project that points at it follows.
 * <p>
 * Graphs refer to other graphs through module nodes, which embed a copy of the
 * module and remember the file it came from as an absolute {@code origin} path
 * (plus a {@code title}, usually the file name). Nested modules sit inside their
 * parent as JSON strings, so the rewrite descends into those as well. Any other
 * value holding a path into the moved item -- absolute, or project-relative like
 * {@code src/helpers.neu} -- is updated the same way, as are the graph's
 * submodule folder and the entry point in {@code project.json}.
 * <p>
 * The work is planned before anything changes: every graph is read and
 * rewritten in memory first, then the file moves, then the rewritten graphs are
 * written. A graph that cannot be parsed is reported and left as it was.
 * Callers save open graphs before and reload them after.
 */
public final class ProjectRefactor {

	/** What a refactoring did. */
	public record Result(File from, File to, List<File> updatedFiles, int references, List<String> warnings) {

		/** One line for a toast: "Renamed a.neu → b.neu · 3 references in 2 graphs updated". */
		public String summary(NeuProject project) {
			boolean sameFolder = from.getParentFile() != null && from.getParentFile().equals(to.getParentFile());
			String verb = sameFolder ? "Renamed " + from.getName() + " → " + to.getName()
					: "Moved " + from.getName() + " → " + project.relativize(to.getParentFile()) + "/";
			if (references == 0) {
				return verb;
			}
			return verb + " · " + references + " reference" + (references == 1 ? "" : "s") + " in "
					+ updatedFiles.size() + " graph" + (updatedFiles.size() == 1 ? "" : "s") + " updated";
		}
	}

	/** A graph that refers to some file, and how many times. */
	public record Usage(File file, int references) {
	}

	private static final Set<String> PROTECTED = Set.of(NeuProject.SRC_DIR, NeuProject.LIB_DIR, NeuProject.RES_DIR, NeuProject.BIN_DIR,
			NeuProject.CONFIG_FILE, ".git", ".gitignore");

	private ProjectRefactor() {
	}

	// Names

	/**
	 * The file a rename of {@code file} to {@code requested} produces. Graphs keep
	 * the {@code .neu} extension: "utils" becomes "utils.neu".
	 *
	 * @throws IllegalArgumentException with a message for the user
	 */
	public static File renameTarget(File file, String requested) {
		String name = requested == null ? "" : requested.strip();
		if (name.isEmpty()) {
			throw new IllegalArgumentException("A name is required.");
		}
		if (name.contains("/") || name.contains("\\")) {
			throw new IllegalArgumentException("Names cannot contain '/'. Use Move To… to put it in another folder.");
		}
		if (name.equals(".") || name.equals("..") || !name.matches("[^:*?\"<>|\\x00-\\x1F]+")) {
			throw new IllegalArgumentException("'" + name + "' is not a valid name. Avoid : * ? \" < > |");
		}
		if (isGraph(file) && !name.toLowerCase(Locale.ROOT).endsWith(".neu")) {
			name += ".neu";
		}
		if (isGraph(file) && name.length() == 4) {
			throw new IllegalArgumentException("A name is required.");
		}
		return new File(file.getParentFile(), name);
	}

	/**
	 * Why {@code file} cannot be renamed or moved, or null when it can: the
	 * project's own folders, and standard-library modules, which are managed from
	 * the Standard Library section.
	 */
	public static String blockedReason(NeuProject project, File file) {
		if (!project.contains(file) || file.getAbsoluteFile().equals(project.root().getAbsoluteFile())) {
			return file.getName() + " is not inside the project.";
		}
		String rel = project.relativize(file);
		if (PROTECTED.contains(rel)) {
			return rel + " is part of the project layout and keeps its name.";
		}
		for (String library : project.libraries()) {
			String libPath = NeuProject.LIB_DIR + "/" + library;
			if (rel.equals(libPath) || libPath.startsWith(rel + "/")) {
				return libPath + " comes from the standard library. Turn it off under Standard Library, or rename it "
						+ "in the library folder, instead.";
			}
		}
		for (String dependency : project.dependencies().keySet()) {
			String depPath = NeuProject.LIB_DIR + "/" + dependency;
			if (rel.equals(depPath) || rel.startsWith(depPath + "/")) {
				return rel + " is a copy from the project dependency '" + dependency
						+ "'. Change it in that project, then sync the dependency.";
			}
		}
		return null;
	}

	// Refactorings

	/** Renames {@code file} in its folder, adding .neu to graphs, and updates every reference. */
	public static Result rename(NeuProject project, File file, String requestedName) throws IOException {
		return move(project, file, renameTarget(file, requestedName));
	}

	/** Moves {@code from} into the folder {@code destinationFolder}, keeping its name. */
	public static Result moveInto(NeuProject project, File from, File destinationFolder) throws IOException {
		return move(project, from, new File(destinationFolder, from.getName()));
	}

	/** Moves or renames {@code from} to {@code to} and updates every reference in the project. */
	public static Result move(NeuProject project, File from, File to) throws IOException {
		from = from.getAbsoluteFile();
		to = to.getAbsoluteFile();
		String blocked = blockedReason(project, from);
		if (blocked != null) {
			throw new IllegalArgumentException(blocked);
		}
		if (!from.exists()) {
			throw new IllegalArgumentException(project.relativize(from) + " no longer exists.");
		}
		if (!project.contains(to)) {
			throw new IllegalArgumentException("The destination must be inside the project.");
		}
		String toRel = project.relativize(to);
		if (toRel.equals(NeuProject.BIN_DIR) || toRel.startsWith(NeuProject.BIN_DIR + "/") || toRel.equals(".git")
				|| toRel.startsWith(".git/")) {
			throw new IllegalArgumentException("Files cannot be moved into " + toRel.split("/")[0] + "/.");
		}
		Path fromPath = normalize(from);
		Path toPath = normalize(to);
		if (fromPath.equals(toPath)) {
			return new Result(from, to, List.of(), 0, List.of());
		}
		if (toPath.startsWith(fromPath)) {
			throw new IllegalArgumentException("A folder cannot be moved into itself.");
		}
		boolean caseOnly = fromPath.toString().equalsIgnoreCase(toPath.toString());
		if (to.exists() && !(caseOnly && Files.isSameFile(from.toPath(), to.toPath()))) {
			throw new IllegalArgumentException(toRel + " already exists.");
		}

		// Everything that moves: the item itself, each graph's submodule folder.
		PathMap map = new PathMap();
		map.add(fromPath, toPath);
		map.addRelative(project.relativize(from), toRel);
		Map<File, File> movedGraphs = new LinkedHashMap<>();
		for (File graph : graphsUnder(from)) {
			File moved = toPath.resolve(fromPath.relativize(normalize(graph))).toFile();
			movedGraphs.put(graph, moved);
			File oldFolder = Submodules.folderFor(graph);
			if (oldFolder.isDirectory()) {
				map.add(normalize(oldFolder), normalize(Submodules.folderFor(moved)));
			}
		}
		if (isGraph(from)) {
			map.titles.put(from.getName(), to.getName());
			map.titles.put(stem(from.getName()), stem(to.getName()));
		}

		// Plan: rewrite every graph that refers to anything that moves.
		List<String> warnings = new ArrayList<>();
		Map<Path, JSONObject> rewritten = new LinkedHashMap<>();
		int references = 0;
		for (File graph : scanSet(project)) {
			try {
				JSONObject json = new JSONObject(Files.readString(graph.toPath(), StandardCharsets.UTF_8));
				Rewriter rewriter = new Rewriter(map);
				rewriter.object(json);
				if (rewriter.count > 0) {
					rewritten.put(normalize(graph), json);
					references += rewriter.count;
				}
			} catch (Exception e) {
				warnings.add("Skipped " + display(project, graph) + ": " + e.getMessage());
			}
		}

		// Apply: move, carry submodules along, write the rewritten graphs.
		if (caseOnly) {
			Path temp = from.toPath().resolveSibling(".neu-rename-" + System.nanoTime());
			Files.move(from.toPath(), temp);
			Files.move(temp, to.toPath());
		} else {
			Files.createDirectories(to.getParentFile().toPath());
			Files.move(from.toPath(), to.toPath());
		}
		for (Map.Entry<File, File> moved : movedGraphs.entrySet()) {
			try {
				Submodules.moveFolder(moved.getKey(), moved.getValue());
			} catch (IOException e) {
				warnings.add("Could not move the submodules of " + moved.getKey().getName() + ": " + e.getMessage());
			}
		}
		List<File> updated = new ArrayList<>();
		for (Map.Entry<Path, JSONObject> entry : rewritten.entrySet()) {
			Path destination = map.apply(entry.getKey());
			try {
				writeAtomically(destination, entry.getValue().toString(4));
				updated.add(destination.toFile());
			} catch (IOException e) {
				warnings.add("Could not update " + display(project, destination.toFile()) + ": " + e.getMessage());
			}
		}

		// Project settings that name paths.
		String main = project.main();
		String newMain = map.applyRelative(main);
		boolean settingsChanged = false;
		if (newMain != null) {
			project.setMain(newMain);
			settingsChanged = true;
		}
		if (project.movePublic(project.relativize(from), toRel)) {
			settingsChanged = true;
		}
		if (settingsChanged) {
			project.save();
		}
		return new Result(from, to, List.copyOf(updated), references, List.copyOf(warnings));
	}

	/**
	 * The graphs in the project (and their submodules) that refer to {@code target}
	 * or anything inside it, excluding {@code target} itself.
	 */
	public static List<Usage> usages(NeuProject project, File target) {
		Path targetPath = normalize(target);
		PathMap map = new PathMap();
		map.add(targetPath, targetPath.resolveSibling(".usage-probe"));
		map.addRelative(project.relativize(target), ".usage-probe");
		List<Usage> usages = new ArrayList<>();
		for (File graph : scanSet(project)) {
			if (normalize(graph).startsWith(targetPath)) {
				continue;
			}
			try {
				Rewriter rewriter = new Rewriter(map);
				rewriter.object(new JSONObject(Files.readString(graph.toPath(), StandardCharsets.UTF_8)));
				if (rewriter.count > 0) {
					usages.add(new Usage(graph, rewriter.count));
				}
			} catch (Exception ignored) {
				// Unreadable graphs cannot refer to anything.
			}
		}
		return usages;
	}

	/** A project-relative name for {@code file}, or "submodule name (of graph)" for submodules. */
	public static String display(NeuProject project, File file) {
		if (project.contains(file)) {
			return project.relativize(file);
		}
		return file.getName() + " (a submodule)";
	}

	// Scanning

	/** Every .neu graph in the project outside bin/ and hidden folders, plus their submodules. */
	private static List<File> scanSet(NeuProject project) {
		Set<File> files = new LinkedHashSet<>();
		List<File> graphs = new ArrayList<>();
		collect(project.root(), project.binDir().getAbsoluteFile(), graphs);
		for (File graph : graphs) {
			files.add(graph.getAbsoluteFile());
			File folder = Submodules.folderFor(graph);
			if (folder.isDirectory()) {
				collect(folder, null, files);
			}
		}
		return new ArrayList<>(files);
	}

	private static List<File> graphsUnder(File item) {
		List<File> graphs = new ArrayList<>();
		if (item.isDirectory()) {
			collect(item, null, graphs);
		} else if (isGraph(item)) {
			graphs.add(item.getAbsoluteFile());
		}
		return graphs;
	}

	private static void collect(File dir, File skip, java.util.Collection<File> out) {
		File[] children = dir.listFiles();
		if (children == null) {
			return;
		}
		java.util.Arrays.sort(children);
		for (File child : children) {
			if (child.isDirectory()) {
				if (!child.getName().startsWith(".") && (skip == null || !child.getAbsoluteFile().equals(skip))) {
					collect(child, skip, out);
				}
			} else if (isGraph(child)) {
				out.add(child.getAbsoluteFile());
			}
		}
	}

	// Rewriting

	/** Old location → new location, for absolute paths and project-relative ones. */
	private static final class PathMap {
		private final List<Path[]> absolute = new ArrayList<>();
		private final List<String[]> relative = new ArrayList<>();
		/** Old module title → new one, for module nodes whose origin moved. */
		final Map<String, String> titles = new LinkedHashMap<>();

		void add(Path from, Path to) {
			absolute.add(new Path[] { from, to });
		}

		void addRelative(String from, String to) {
			// Bare names ("helpers.neu") are too likely to be ordinary text.
			if (from.contains("/") && !from.startsWith("/")) {
				relative.add(new String[] { from, to });
			}
		}

		Path apply(Path path) {
			for (Path[] entry : absolute) {
				if (path.startsWith(entry[0])) {
					return entry[1].resolve(entry[0].relativize(path));
				}
			}
			return path;
		}

		/** The new form of a path-like string, or null when it does not point at anything that moved. */
		String applyString(String value) {
			if (value.isEmpty() || value.length() > 4096 || value.indexOf('\n') >= 0) {
				return null;
			}
			if (looksAbsolute(value)) {
				try {
					Path path = Path.of(value).normalize();
					Path moved = apply(path);
					return moved == path ? null : moved.toString();
				} catch (InvalidPathException e) {
					return null;
				}
			}
			return applyRelative(value);
		}

		String applyRelative(String value) {
			String clean = value.replace('\\', '/');
			while (clean.startsWith("./")) {
				clean = clean.substring(2);
			}
			for (String[] entry : relative) {
				if (clean.equals(entry[0])) {
					return entry[1];
				}
				if (clean.startsWith(entry[0] + "/")) {
					return entry[1] + clean.substring(entry[0].length());
				}
			}
			return null;
		}

		private static boolean looksAbsolute(String value) {
			return value.startsWith("/") || value.matches("^[A-Za-z]:[\\\\/].*") || value.startsWith("\\\\");
		}
	}

	/** Walks a graph document, rewriting paths in place and counting what changed. */
	private static final class Rewriter {
		private final PathMap map;
		int count;

		Rewriter(PathMap map) {
			this.map = map;
		}

		void object(JSONObject object) {
			String originBefore = object.optString("origin", null);
			for (String key : new ArrayList<>(object.keySet())) {
				Object value = object.opt(key);
				Object updated = value(value);
				if (updated != value) {
					object.put(key, updated);
				}
			}
			// A module node titled after its file takes the new name with it.
			String originAfter = object.optString("origin", null);
			if (originBefore != null && !originBefore.equals(originAfter) && object.has("title")) {
				String title = object.optString("title", "");
				String renamed = map.titles.get(title);
				String oldName = nameOf(originBefore);
				if (renamed != null && (title.equals(oldName) || title.equals(stem(oldName)))) {
					object.put("title", renamed);
				}
			}
		}

		/** Returns {@code value} itself when nothing in it changed. */
		private Object value(Object value) {
			if (value instanceof JSONObject object) {
				object(object);
				return value;
			}
			if (value instanceof JSONArray array) {
				for (int i = 0; i < array.length(); i++) {
					Object item = array.opt(i);
					Object updated = value(item);
					if (updated != item) {
						array.put(i, updated);
					}
				}
				return value;
			}
			if (value instanceof String text) {
				return string(text);
			}
			return value;
		}

		private Object string(String text) {
			String trimmed = text.strip();
			if (trimmed.startsWith("{") && trimmed.contains("\"nodes\"")) {
				// A nested module stored as a JSON string.
				try {
					JSONObject nested = new JSONObject(trimmed);
					int before = count;
					object(nested);
					return count > before ? nested.toString() : text;
				} catch (Exception notJson) {
					return text;
				}
			}
			String moved = map.applyString(text);
			if (moved == null || moved.equals(text)) {
				return text;
			}
			count++;
			return moved;
		}
	}

	// Helpers

	private static boolean isGraph(File file) {
		return file.getName().toLowerCase(Locale.ROOT).endsWith(".neu") && !file.isDirectory();
	}

	private static String stem(String name) {
		return name.toLowerCase(Locale.ROOT).endsWith(".neu") ? name.substring(0, name.length() - 4) : name;
	}

	private static String nameOf(String path) {
		String clean = path.replace('\\', '/');
		int slash = clean.lastIndexOf('/');
		return slash < 0 ? clean : clean.substring(slash + 1);
	}

	private static Path normalize(File file) {
		return file.toPath().toAbsolutePath().normalize();
	}

	private static void writeAtomically(Path destination, String content) throws IOException {
		Files.createDirectories(destination.getParent());
		Path temp = destination.resolveSibling("." + destination.getFileName() + ".partial");
		Files.writeString(temp, content, StandardCharsets.UTF_8);
		try {
			Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
		}
	}

}
