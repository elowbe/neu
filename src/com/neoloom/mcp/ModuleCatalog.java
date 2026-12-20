package com.neoloom.mcp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.main.NeuNode;

/**
 * The custom modules installed in the projects folder: every {@code .neu} file
 * with Module Input or Module Output nodes, which {@code createmodule} can drop
 * into a graph. Files are read as JSON rather than instantiated, and cached by
 * modification time, so listing a few hundred projects stays cheap.
 */
final class ModuleCatalog {

	record Endpoint(String label, String type, String defaultValue, String options, double y) {
	}

	/**
	 * @param path    the createmodule path: relative to the projects folder, '/'
	 *                separators, no extension
	 * @param file    the .neu file
	 * @param nodes   node class simple names to counts, for a sense of what it does
	 * @param modules createmodule paths of modules it uses
	 */
	record Module(String path, Path file, List<Endpoint> inputs, List<Endpoint> outputs, Map<String, Integer> nodes,
			Set<String> modules) {
		boolean isModule() {
			return !inputs.isEmpty() || !outputs.isEmpty();
		}

		/** One line: {@code path : (input Type, ...) ; (output Type, ...)}. */
		String summary() {
			return path + " : (" + endpoints(inputs) + ") ; (" + endpoints(outputs) + ")";
		}

		private static String endpoints(List<Endpoint> endpoints) {
			List<String> parts = new ArrayList<>();
			for (Endpoint endpoint : endpoints) {
				parts.add(endpoint.label() + " " + endpoint.type());
			}
			return String.join(", ", parts);
		}
	}

	private record Cached(long modified, long size, Module module) {
	}

	private static final Set<String> SKIPPED_DIRS = Set.of(".git", "node_modules", "__pycache__");
	private static final Set<String> MODULE_NODES = Set.of("com.loom.graph.nodes.ModuleNode",
			"com.loom.graph.nodes.SpawnModuleNode");

	private final Supplier<Path> projectsDir;
	private final Map<Path, Cached> cache = new ConcurrentHashMap<>();

	ModuleCatalog(Supplier<Path> projectsDir) {
		this.projectsDir = projectsDir;
	}

	Path root() {
		return projectsDir.get().toAbsolutePath().normalize();
	}

	/** Every module in the projects folder, sorted by path. */
	List<Module> modules() throws IOException {
		return scan(true);
	}

	/** Every readable graph in the folder, with or without module endpoints, sorted by path. */
	List<Module> graphs() throws IOException {
		return scan(false);
	}

	private List<Module> scan(boolean modulesOnly) throws IOException {
		Path root = root();
		List<Module> modules = new ArrayList<>();
		if (!Files.isDirectory(root)) {
			return modules;
		}
		Set<Path> seen = new LinkedHashSet<>();
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
				String name = String.valueOf(dir.getFileName());
				// A Neu project's bin/ holds build output (container contexts carry project copies).
				boolean projectOutput = root.equals(dir.getParent()) && name.equals("bin")
						&& Files.isRegularFile(root.resolve("project.json"));
				return !dir.equals(root) && (SKIPPED_DIRS.contains(name) || name.startsWith(".") || projectOutput)
						? FileVisitResult.SKIP_SUBTREE
						: FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
				if (attrs.isRegularFile() && file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".neu")) {
					seen.add(file);
					Module module = load(root, file, attrs);
					if (module != null && (module.isModule() || !modulesOnly)) {
						modules.add(module);
					}
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) {
				return FileVisitResult.CONTINUE;
			}
		});
		cache.keySet().retainAll(seen);
		modules.sort(Comparator.comparing(module -> module.path().toLowerCase(Locale.ROOT)));
		return modules;
	}

	/**
	 * Resolves a module the way createmodule does inside the projects folder:
	 * the path as given or with {@code .neu} added, relative to the projects
	 * folder unless absolute.
	 */
	Module find(String path) throws IOException {
		String trimmed = path.strip().replace('\\', '/');
		if (trimmed.startsWith("projects/")) {
			trimmed = trimmed.substring("projects/".length());
		}
		Path root = root();
		for (String candidate : new String[] { trimmed,
				trimmed.toLowerCase(Locale.ROOT).endsWith(".neu") ? null : trimmed + ".neu" }) {
			if (candidate == null) {
				continue;
			}
			Path file = Path.of(candidate);
			file = file.isAbsolute() ? file : root.resolve(candidate);
			if (Files.isRegularFile(file)) {
				return load(root, file.normalize(), Files.readAttributes(file, BasicFileAttributes.class));
			}
		}
		return null;
	}

	private Module load(Path root, Path file, BasicFileAttributes attrs) {
		long modified = attrs.lastModifiedTime().toMillis();
		Cached cached = cache.get(file);
		if (cached != null && cached.modified() == modified && cached.size() == attrs.size()) {
			return cached.module();
		}
		Module module;
		try {
			module = parse(root, file, new JSONObject(Files.readString(file, StandardCharsets.UTF_8)));
		} catch (IOException | RuntimeException e) {
			// Not a readable graph; leave it out.
			module = null;
		}
		cache.put(file, new Cached(modified, attrs.size(), module));
		return module;
	}

	static Module parse(Path root, Path file, JSONObject graph) {
		List<Endpoint> inputs = new ArrayList<>();
		List<Endpoint> outputs = new ArrayList<>();
		Map<String, Integer> nodes = new TreeMap<>();
		Set<String> modules = new LinkedHashSet<>();
		JSONArray list = graph.optJSONArray("nodes");
		for (int i = 0; list != null && i < list.length(); i++) {
			JSONObject node = list.optJSONObject(i);
			if (node == null) {
				continue;
			}
			String className = node.optString("class");
			JSONObject properties = node.optJSONObject("properties");
			if (properties == null) {
				properties = new JSONObject();
			}
			String simple = className.substring(className.lastIndexOf('.') + 1);
			if (simple.equals("ModuleInputNode") || simple.equals("ModuleOutputNode")) {
				String type = friendlyType(properties.optString("type", "java.lang.Object"));
				String defaultValue = properties.has("quick_value") && !properties.isNull("quick_value")
						? String.valueOf(properties.get("quick_value"))
						: "";
				// Non-Select endpoints also carry the type picker's choices; only Select options mean anything.
				String options = type.equals("Select") ? selectOptions(node, properties) : "";
				Endpoint endpoint = new Endpoint(properties.optString("label", ""), type, defaultValue, options,
						properties.optDouble("y", 0));
				(simple.equals("ModuleInputNode") ? inputs : outputs).add(endpoint);
				continue;
			}
			nodes.merge(simple.isEmpty() ? "?" : simple, 1, Integer::sum);
			if (MODULE_NODES.contains(className)) {
				String origin = properties.optString("origin", "");
				if (!origin.isBlank()) {
					modules.add(modulePath(root, Path.of(origin)));
				}
			}
		}
		// The module node lists its terminals top to bottom, like the endpoints inside.
		Comparator<Endpoint> byPosition = Comparator.comparingDouble(Endpoint::y);
		inputs.sort(byPosition);
		outputs.sort(byPosition);
		return new Module(modulePath(root, file), file, List.copyOf(inputs), List.copyOf(outputs), nodes, modules);
	}

	private static String selectOptions(JSONObject node, JSONObject properties) {
		JSONArray attributes = node.optJSONArray("attributes");
		for (int i = 0; attributes != null && i < attributes.length(); i++) {
			JSONObject attribute = attributes.optJSONObject(i);
			if (attribute != null && "value".equals(attribute.optString("label"))
					&& !attribute.optString("options", "").isBlank()) {
				return attribute.optString("options");
			}
		}
		return properties.optString("options", "");
	}

	/** Path relative to the projects folder without {@code .neu}, or absolute if outside it. */
	static String modulePath(Path root, Path file) {
		Path absolute = file.toAbsolutePath().normalize();
		String path = (absolute.startsWith(root) ? root.relativize(absolute) : absolute).toString().replace('\\', '/');
		return path.toLowerCase(Locale.ROOT).endsWith(".neu") ? path.substring(0, path.length() - 4) : path;
	}

	/** The names createinput and the module node editor use, e.g. Text, Select, Image. */
	static String friendlyType(String className) {
		switch (className) {
		case "com.loom.Video":
		case "com.jinteractive.media.Video":
			return "Video";
		case "com.loom.Audio":
			return "Audio";
		case "java.util.ArrayList":
		case "java.util.List":
			return "List";
		default:
			break;
		}
		try {
			return NeuNode.classToString(Class.forName(className, false, ModuleCatalog.class.getClassLoader()));
		} catch (ClassNotFoundException | LinkageError e) {
			return "Any";
		}
	}
}
