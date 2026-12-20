package com.neoloom.main;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.stream.Stream;

import com.jinteractive.main.Console;
import com.jinteractive.main.FileTrees;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleNode;

/**
 * Submodules: small module graphs built for one .neu file, such as a row that a
 * button adds to a list or a calculation run once per item. Each .neu file gets
 * its own folder under {@code <app folder>/submodules}, named after the file plus
 * a hash of its path so files with the same name do not share one:
 *
 * <pre>
 * submodules/
 *   todo-app-1a2b3c4d/        submodules of .../todo-app.neu
 *     source.txt              which .neu file the folder belongs to
 *     todo-row.neu
 *     math/average.neu        names may contain '/' to group them
 *   unsaved/untitled-5e6f7a8b/  a graph that has not been saved yet
 * </pre>
 *
 * A graph refers to a submodule as {@code submodule:<name>}, which createmodule
 * resolves against the graph's own folder. Instances embed a copy of the
 * submodule like any module and remember the file as their origin.
 * <p>
 * Graphs in a Neu project are different: their submodules are the project's
 * own modules, so the folder is the project's {@code src/} and a name such as
 * {@code ui/todo-row} means {@code src/ui/todo-row.neu}, shared by every graph
 * of the project.
 */
public final class Submodules {

	public static final String PREFIX = "submodule:";
	private static final String SOURCE_FILE = "source.txt";
	private static final String UNSAVED = "unsaved";

	/** Folder keys for graphs that have no file yet, stable while the tab is open. */
	private static final Map<NeuGraph, String> unsavedKeys = Collections.synchronizedMap(new WeakHashMap<>());

	private Submodules() {
	}

	/**
	 * The project {@code graph} belongs to: the one its file is in, or for a graph
	 * not saved yet, the project open in Neu. Null outside projects.
	 */
	public static com.neoloom.project.NeuProject projectOf(NeuGraph graph) {
		com.neoloom.project.NeuProject open = Neu.neu == null ? null : Neu.neu.currentProject();
		if (graph == null || graph.file == null) {
			return open;
		}
		if (open != null && open.contains(graph.file)) {
			return open;
		}
		File root = com.neoloom.project.NeuProject.findProjectRoot(graph.file);
		if (root == null) {
			return null;
		}
		try {
			return com.neoloom.project.NeuProject.open(root);
		} catch (IOException e) {
			return null;
		}
	}

	/** The folder holding {@code graph}'s submodules: its project's src/, or its own folder. It may not exist yet. */
	public static File folder(NeuGraph graph) {
		com.neoloom.project.NeuProject project = projectOf(graph);
		if (project != null) {
			return project.srcDir();
		}
		if (graph.file != null) {
			return new File(NeuFiles.submodules(), key(graph.file));
		}
		String key = unsavedKeys.computeIfAbsent(graph,
				g -> "untitled-" + UUID.randomUUID().toString().substring(0, 8));
		return new File(new File(NeuFiles.submodules(), UNSAVED), key);
	}

	/** The submodule folder belonging to the saved graph {@code neuFile}. It may not exist yet. */
	public static File folderFor(File neuFile) {
		return new File(NeuFiles.submodules(), key(neuFile));
	}

	/**
	 * Moves the submodules of {@code previousFile} to the folder for {@code newFile}
	 * after the graph itself was renamed or moved. Unlike {@link #fileChanged} the
	 * old folder is not kept, since no file uses it any more. Files already in the
	 * destination (left over from an earlier graph with that path) are replaced.
	 * References inside the moved files are not touched here; the project
	 * refactoring that calls this rewrites them.
	 *
	 * @return true when there was a folder to move
	 */
	public static boolean moveFolder(File previousFile, File newFile) throws IOException {
		File from = folderFor(previousFile);
		File to = folderFor(newFile);
		if (!from.isDirectory() || from.getAbsoluteFile().equals(to.getAbsoluteFile())) {
			return false;
		}
		if (!to.exists()) {
			Files.createDirectories(to.getParentFile().toPath());
			Files.move(from.toPath(), to.toPath());
		} else {
			Path source = from.toPath();
			try (Stream<Path> files = Files.walk(source)) {
				for (Path path : (Iterable<Path>) files::iterator) {
					Path target = to.toPath().resolve(source.relativize(path).toString());
					if (Files.isDirectory(path)) {
						Files.createDirectories(target);
					} else {
						Files.move(path, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					}
				}
			}
			FileTrees.delete(source);
		}
		writeSource(to, newFile);
		return true;
	}

	/** {@code <file name without .neu>-<first 8 hex digits of SHA-256(absolute path)>}. */
	static String key(File neuFile) {
		File absolute = neuFile.getAbsoluteFile().toPath().normalize().toFile();
		String stem = absolute.getName();
		if (stem.toLowerCase(Locale.ROOT).endsWith(".neu")) {
			stem = stem.substring(0, stem.length() - 4);
		}
		stem = stem.replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("^[-.]+|-+$", "");
		if (stem.isEmpty()) {
			stem = "graph";
		}
		return stem + "-" + sha256(absolute.getPath()).substring(0, 8);
	}

	/**
	 * Checks and tidies a submodule name: optional {@code submodule:} prefix and
	 * {@code .neu} extension are dropped, letters, digits, '-', '_', '.', spaces
	 * and '/' between folders are allowed.
	 *
	 * @throws IllegalArgumentException with a message fit for the agent
	 */
	public static String normalizeName(String name) {
		String trimmed = name == null ? "" : name.strip().replace('\\', '/');
		if (trimmed.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
			trimmed = trimmed.substring(PREFIX.length()).strip();
		}
		if (trimmed.toLowerCase(Locale.ROOT).endsWith(".neu")) {
			trimmed = trimmed.substring(0, trimmed.length() - 4);
		}
		List<String> parts = new ArrayList<>();
		for (String part : trimmed.split("/+")) {
			String clean = part.strip();
			if (clean.isEmpty()) {
				continue;
			}
			if (clean.equals(".") || clean.equals("..") || clean.startsWith(".")
					|| !clean.matches("[A-Za-z0-9 ._-]+")) {
				throw new IllegalArgumentException("Invalid submodule name '" + name + "'. Use letters, digits, "
						+ "'-', '_' and '/' to group, e.g. 'todo-row' or 'ui/todo-row'.");
			}
			parts.add(clean);
		}
		if (parts.isEmpty()) {
			throw new IllegalArgumentException("A submodule name is required, e.g. 'todo-row'.");
		}
		return String.join("/", parts);
	}

	/** The .neu file for submodule {@code name} of {@code graph}. It may not exist yet. */
	public static File file(NeuGraph graph, String name) {
		String normalized = normalizeName(name);
		if (projectOf(graph) != null && normalized.startsWith("src/")) {
			// Project paths are written relative to src/, but accept the full form too.
			normalized = normalized.substring(4);
		}
		return new File(folder(graph), normalized + ".neu");
	}

	/** Whether a createmodule path names a submodule rather than a file. */
	public static boolean isReference(String path) {
		return path != null && path.strip().regionMatches(true, 0, PREFIX, 0, PREFIX.length());
	}

	/** The existing file a {@code submodule:<name>} reference points to, or null. */
	public static File resolve(NeuGraph graph, String reference) {
		try {
			File file = file(graph, reference);
			return file.isFile() ? file : null;
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** Creates the graph's folder and notes which .neu file it belongs to. */
	public static File ensureFolder(NeuGraph graph) throws IOException {
		File folder = folder(graph);
		Files.createDirectories(folder.toPath());
		if (projectOf(graph) == null) {
			writeSource(folder, graph.file);
		}
		return folder;
	}

	private static void writeSource(File folder, File neuFile) throws IOException {
		String source = neuFile == null ? "Submodules of a graph that has not been saved yet.\n"
				: "Submodules of " + neuFile.getAbsolutePath() + "\n";
		Files.writeString(new File(folder, SOURCE_FILE).toPath(), source, StandardCharsets.UTF_8);
	}

	/** The module nodes in {@code graph} that are instances of {@code submodule}. */
	public static List<ModuleNode> instances(NeuGraph graph, File submodule) {
		List<ModuleNode> found = new ArrayList<>();
		if (graph.graph == null) {
			return found;
		}
		Path target = submodule.getAbsoluteFile().toPath().normalize();
		for (Node node : new ArrayList<>(graph.graph.getNodeList())) {
			if (node instanceof ModuleNode module) {
				String origin = module.properties.optString("origin", "").strip();
				if (!origin.isEmpty() && new File(origin).getAbsoluteFile().toPath().normalize().equals(target)) {
					found.add(module);
				}
			}
		}
		return found;
	}

	/**
	 * Call after {@code graph.file} changed (first save or Save As) to bring its
	 * submodules along to the folder for the new file, and point the graph's
	 * module nodes at the new copies. A graph that was never saved hands its
	 * folder over; a saved one is copied, since the old file still uses it.
	 */
	public static void fileChanged(NeuGraph graph, File previousFile) {
		File from;
		if (previousFile == null) {
			String key = unsavedKeys.remove(graph);
			if (key == null) {
				return;
			}
			from = new File(new File(NeuFiles.submodules(), UNSAVED), key);
		} else {
			from = new File(NeuFiles.submodules(), key(previousFile));
		}
		File to = folder(graph);
		if (!from.isDirectory() || from.getAbsoluteFile().equals(to.getAbsoluteFile())) {
			return;
		}
		String fromPrefix = from.getAbsolutePath() + File.separator;
		String toPrefix = to.getAbsolutePath() + File.separator;
		try {
			Path source = from.toPath();
			try (Stream<Path> files = Files.walk(source)) {
				for (Path path : (Iterable<Path>) files::iterator) {
					Path target = to.toPath().resolve(source.relativize(path).toString());
					if (Files.isDirectory(path)) {
						Files.createDirectories(target);
					} else if (path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".neu")
							&& !Files.exists(target)) {
						// Submodules that use each other refer to the old folder.
						String text = Files.readString(path, StandardCharsets.UTF_8);
						Files.writeString(target, text.replace(jsonEscape(fromPrefix), jsonEscape(toPrefix)),
								StandardCharsets.UTF_8);
					}
				}
			}
			if (projectOf(graph) == null) {
				writeSource(to, graph.file);
			}
			if (previousFile == null) {
				FileTrees.delete(source);
			}
		} catch (IOException e) {
			Console.log("Could not move the submodules in " + from + " to " + to + ": " + e.getMessage());
			return;
		}
		if (graph.graph == null) {
			return;
		}
		for (Node node : new ArrayList<>(graph.graph.getNodeList())) {
			if (node instanceof ModuleNode module) {
				String origin = module.properties.optString("origin", "");
				if (origin.startsWith(fromPrefix)) {
					module.properties.put("origin", toPrefix + origin.substring(fromPrefix.length()));
				}
			}
		}
	}

	private static String jsonEscape(String text) {
		return text.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	private static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
