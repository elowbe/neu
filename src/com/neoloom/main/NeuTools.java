package com.neoloom.main;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The user's tools: any .neu file they have marked as one in Settings > Tools.
 * The registry lives separately so replacing runtime settings cannot reset it.
 */
public final class NeuTools {

	/** settings.json key holding the registered tools. */
	public static final String SETTINGS_KEY = "tool_files";

	public record Tool(String id, String name, String path) {
		public Tool {
			id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id.trim();
			path = path == null ? "" : path.trim();
			name = name == null || name.isBlank() ? defaultName(path) : name.trim();
		}

		public File file() {
			return new File(path);
		}
	}

	private NeuTools() {
	}

	public static Tool create(String name, String path) {
		return new Tool(null, name, path);
	}

	/** A file's name without its .neu extension. */
	public static String defaultName(String path) {
		String name = path == null ? "" : new File(path).getName();
		return name.toLowerCase().endsWith(".neu") ? name.substring(0, name.length() - 4) : name;
	}

	/** Menus can still open if the registry is temporarily unavailable. */
	public static List<Tool> load() {
		try {
			return loadForEditing();
		} catch (Exception error) {
			error.printStackTrace();
			return List.of();
		}
	}

	public static List<Tool> loadForEditing() throws IOException {
		Path registry = NeuFiles.file("tools.json").toPath();
		if (Files.notExists(registry)) {
			return update(tools -> { }); // First use, migrate under the writer lock.
		}
		return readRegistry(registry);
	}

	private static List<Tool> readRegistry(Path registry) throws IOException {
		return fromJson(new JSONObject(Files.readString(registry)).getJSONArray(SETTINGS_KEY));
	}

	private static List<Tool> migrate(Path settings) throws IOException {
		if (!Files.notExists(settings)) {
			JSONObject json = new JSONObject(Files.readString(settings));
			if (json.has(SETTINGS_KEY)) {
				return fromJson(json.getJSONArray(SETTINGS_KEY));
			}
		}
		return legacyFolderTools();
	}

	/** Serialize read-modify-write across threads and running copies of Neu. */
	private static synchronized List<Tool> update(Consumer<List<Tool>> edit) throws IOException {
		Path registry = NeuFiles.file("tools.json").toPath();
		Path directory = registry.getParent();
		try (FileChannel channel = FileChannel.open(directory.resolve("tools.json.lock"),
				StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				var lock = channel.lock()) {
			boolean firstUse = Files.notExists(registry);
			List<Tool> tools = firstUse ? migrate(directory.resolve("settings.json")) : readRegistry(registry);
			List<Tool> before = List.copyOf(tools);
			edit.accept(tools);
			if (firstUse || !before.equals(tools)) {
				Path temp = Files.createTempFile(directory, ".tools-", ".tmp");
				try {
					Files.writeString(temp, new JSONObject().put(SETTINGS_KEY, toJson(tools)).toString(4));
					Files.move(temp, registry, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} finally {
					Files.deleteIfExists(temp);
				}
			}
			return tools;
		}
	}

	public static void saveChanges(List<Tool> original, List<Tool> edited) throws IOException {
		if (original.equals(edited)) {
			return;
		}
		update(current -> {
			if (!current.equals(original) && !current.equals(edited)) {
				throw new IllegalStateException("Tools changed elsewhere. Reopen Settings before editing tools.");
			}
			current.clear();
			current.addAll(edited);
		});
	}

	public static void register(File file) throws IOException {
		String path = file.getAbsolutePath();
		update(tools -> {
			if (tools.stream().noneMatch(tool -> samePath(tool.path(), path))) {
				tools.add(create(null, path));
			}
		});
	}

	public static void unregister(File file) throws IOException {
		update(tools -> tools.removeIf(tool -> samePath(tool.path(), file.getAbsolutePath())));
	}

	public static boolean samePath(String a, String b) {
		return new File(a).getAbsoluteFile().toPath().normalize()
				.equals(new File(b).getAbsoluteFile().toPath().normalize());
	}

	private static List<Tool> legacyFolderTools() {
		List<Tool> tools = new ArrayList<>();
		File[] files = NeuFiles.tools().listFiles((dir, name) -> name.toLowerCase().endsWith(".neu"));
		if (files != null) {
			Arrays.sort(files);
			for (File file : files) {
				tools.add(create(null, file.getAbsolutePath()));
			}
		}
		return tools;
	}

	private static List<Tool> fromJson(JSONArray array) {
		List<Tool> tools = new ArrayList<>();
		for (int i = 0; i < array.length(); i++) {
			JSONObject entry = array.getJSONObject(i);
			if (entry.getString("path").isBlank()) {
				throw new IllegalStateException("Missing tool path in registry");
			}
			tools.add(new Tool(entry.optString("id", null), entry.optString("name", null), entry.optString("path")));
		}
		return tools;
	}

	private static JSONArray toJson(List<Tool> tools) {
		JSONArray array = new JSONArray();
		for (Tool tool : tools) {
			if (!tool.path().isEmpty()) {
				array.put(new JSONObject().put("id", tool.id()).put("name", tool.name()).put("path", tool.path()));
			}
		}
		return array;
	}
}
