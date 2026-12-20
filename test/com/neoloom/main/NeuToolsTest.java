package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.neoloom.main.NeuTools.Tool;

/** Standalone regression test. Run in its own JVM so AppDirs is isolated. */
public final class NeuToolsTest {
	@Test
	void regression() throws Exception {
		Path root = Files.createTempDirectory("neu-tools-test");
		System.setProperty("app.dir", root.toString());
		AppDirs.init("Neu");
		check(Files.isSameFile(NeuFiles.root().toPath(), root), "Expected isolated app data");
		try {
			testRegistry(root);
		} finally {
			try (var paths = Files.walk(root)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(path);
				}
			}
		}
	}

	private static void testRegistry(Path root) throws Exception {
		Path settings = NeuFiles.settings().toPath();
		Path registry = root.resolve("tools.json");
		Path legacy = Files.createFile(NeuFiles.tools().toPath().resolve("legacy.neu"));
		Files.writeString(settings, "{");
		try {
			NeuTools.loadForEditing();
			throw new AssertionError("Accepted a partial settings file");
		} catch (JSONException expected) {
			check(!Files.exists(registry) && Files.readString(settings).equals("{"), "Reset unreadable settings");
		}

		Tool custom = new Tool("id", "Custom name", root.resolve("offline.neu").toString());
		JSONObject entry = new JSONObject().put("id", custom.id()).put("name", custom.name()).put("path", custom.path());
		Files.writeString(settings, new JSONObject().put("tool_files", new JSONArray().put(entry)).toString());
		List<Tool> initial = NeuTools.loadForEditing();
		check(initial.equals(List.of(custom)), "Lost the saved tool during migration");
		Files.writeString(settings, "{}");
		check(NeuTools.load().equals(initial), "Runtime settings replacement reset tools");

		NeuTools.register(legacy.toFile());
		NeuTools.saveChanges(initial, initial);
		check(NeuTools.load().size() == 2, "Unrelated settings save removed a tool");
		try {
			NeuTools.saveChanges(initial, List.of());
			throw new AssertionError("Stale editor overwrote a newer registration");
		} catch (IllegalStateException expected) {
			check(NeuTools.load().size() == 2, "Conflict changed tools");
		}
		NeuTools.saveChanges(NeuTools.load(), List.of());
		check(NeuTools.load().isEmpty(), "Restored deliberately removed tools");

		try (var pool = Executors.newFixedThreadPool(6)) {
			var writes = IntStream.range(0, 30).mapToObj(i -> pool.submit(() -> {
				NeuTools.register(root.resolve(i + ".neu").toFile());
				NeuTools.loadForEditing();
				return null;
			})).toList();
			for (Future<?> write : writes) {
				write.get();
			}
		}
		check(NeuTools.load().size() == 30, "Lost concurrent registrations");
		Files.writeString(registry, "{");
		try {
			NeuTools.register(legacy.toFile());
			throw new AssertionError("Replaced unreadable registry");
		} catch (JSONException expected) {
			check(Files.readString(registry).equals("{"), "Reset damaged registry");
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
