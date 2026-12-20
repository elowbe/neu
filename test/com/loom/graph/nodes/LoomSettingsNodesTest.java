package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.Constants;
import com.loom.LoomSettings;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Graph;
import com.loom.ollama.OllamaUtility;

/** Lightweight regression test. */
public final class LoomSettingsNodesTest {

	@Test
	void regression() throws Exception {
		Path directory = Files.createTempDirectory("loom-settings-nodes-");
		String previousAppDirectory = System.getProperty("app.dir");
		try {
			System.setProperty("app.dir", directory.toString());
			AppDirs.init("LoomSettingsNodesTest");
			verifyDirectory(directory.toRealPath());
			verifyDefaults();
			verifyDedicatedUrls(directory);
			verifyGenericChanges(directory);
			verifyReplacement(directory);
			verifyInvalidUrl();
			verifyEditorUpdates(directory);
			System.out.println("Loom settings node tests passed");
		} finally {
			if (previousAppDirectory == null) {
				System.clearProperty("app.dir");
			} else {
				System.setProperty("app.dir", previousAppDirectory);
			}
			try (var paths = Files.walk(directory)) {
				paths.sorted(Comparator.reverseOrder()).forEach(path -> delete(path));
			}
		}
	}

	private static void verifyDirectory(Path directory) {
		GetLoomSettingsDirectoryNode node = new GetLoomSettingsDirectoryNode(new Graph());
		node.execute();
		check(Boolean.TRUE.equals(node.getAttribute("success").getValue()), "directory lookup must succeed");
		check(directory.toString().equals(node.getAttribute("directoryPath").getValue()),
				"directory node must return the active host data directory");
		check(node.getAttribute("settingsPath").getValue().toString().endsWith("settings.json"),
				"directory node must return the settings file path");
		check(ImageToPixelNode.toolRoot().equals(directory.resolve("image-to-pixel")),
				"the pixel converter must keep its executable and packages in the active app's data directory");
	}

	private static void verifyDefaults() {
		GetLoomSettingsNode node = new GetLoomSettingsNode(new Graph());
		node.execute();
		check(Boolean.TRUE.equals(node.getAttribute("success").getValue()), "settings lookup must succeed");
		check("http://localhost:11434".equals(node.getAttribute("ollamaUrl").getValue()),
				"default Ollama URL must be exposed");
		check(LoomComfyUI.DEFAULT_COMFY_URL.equals(node.getAttribute("comfyUIUrl").getValue()),
				"default ComfyUI URL must be exposed");
	}

	private static void verifyDedicatedUrls(Path directory) throws Exception {
		ModifyLoomSettingsNode node = new ModifyLoomSettingsNode(new Graph());
		node.getAttribute("ollamaUrl").setValue("http://127.0.0.1:22434/");
		node.getAttribute("comfyUIUrl").setValue("http://127.0.0.1:28188/");
		node.execute();
		check(Boolean.TRUE.equals(node.getAttribute("success").getValue()), "dedicated URL update must succeed");
		JSONObject saved = readSettings(directory);
		check("http://127.0.0.1:22434".equals(saved.getString("llm_server_url")),
				"Ollama URL must be normalized and saved");
		check(saved.getString("llm_server_url").equals(saved.getString("ollama_host")),
				"both Ollama setting names must stay synchronized");
		check("http://127.0.0.1:28188".equals(saved.getString("comfy_url")),
				"ComfyUI URL must be normalized and saved");
		check(saved.getString("llm_server_url").equals(OllamaUtility.HOST_URL),
				"Ollama URL must be applied immediately");
		check((OllamaUtility.HOST_URL + "/").equals(Constants.OLLAMA_URL),
				"legacy runtime Ollama URL must be applied immediately");
		check(saved.getString("comfy_url").equals(LoomComfyUI.COMFY_URL),
				"ComfyUI URL must be applied immediately");
	}

	private static void verifyGenericChanges(Path directory) throws Exception {
		ModifyLoomSettingsNode merge = new ModifyLoomSettingsNode(new Graph());
		merge.getAttribute("settings").setValue(new JSONObject().put("custom", 7));
		merge.execute();
		check(readSettings(directory).getInt("custom") == 7, "JSON settings must merge into the file");

		ModifyLoomSettingsNode remove = new ModifyLoomSettingsNode(new Graph());
		remove.getAttribute("key").setValue("custom");
		remove.getAttribute("remove").setValue(true);
		remove.execute();
		check(!readSettings(directory).has("custom"), "generic key removal must be persisted");
	}

	private static void verifyReplacement(Path directory) throws Exception {
		ModifyLoomSettingsNode node = new ModifyLoomSettingsNode(new Graph());
		node.getAttribute("settings").setValue(new JSONObject().put("replacement", true));
		node.getAttribute("replace").setValue(true);
		node.execute();
		JSONObject saved = readSettings(directory);
		check(saved.getBoolean("replacement"), "replacement settings must be saved");
		check(saved.has("llm_server_url") && saved.has("comfy_url"),
				"required runtime URL defaults must be restored after replacement");
	}

	private static void verifyInvalidUrl() {
		ModifyLoomSettingsNode node = new ModifyLoomSettingsNode(new Graph());
		node.getAttribute("ollamaUrl").setValue("ftp://localhost:11434");
		node.execute();
		check(Boolean.FALSE.equals(node.getAttribute("success").getValue()), "invalid URLs must fail");
		check(node.getAttribute("error").getValue().toString().contains("http://"),
				"invalid URL failures must explain the accepted schemes");
	}

	private static void verifyEditorUpdates(Path directory) throws Exception {
		Path file = directory.resolve("settings.json");
		Files.writeString(file, "{\"theme\":\"夜\",\"visits\":0}");
		try (var pool = Executors.newFixedThreadPool(4)) {
			Future<?>[] saves = new Future<?>[24];
			for (int i = 0; i < saves.length; i++) {
				saves[i] = pool.submit(() -> {
					LoomSettings.edit(json -> json.increment("visits"));
					// A reader outside LoomSettings, such as the CLI probe, needs a complete file.
					check(readSettings(directory).getString("theme").equals("夜"), "keep unrelated preferences");
					return null;
				});
			}
			for (Future<?> save : saves) save.get();
			check(readSettings(directory).getInt("visits") == saves.length, "concurrent edits must all persist");
		}
		Files.writeString(file, "{incomplete");
		try {
			LoomSettings.edit(json -> json.put("visits", 1));
			throw new AssertionError("An edit must reject malformed settings");
		} catch (IllegalStateException expected) {
			check(Files.readString(file).equals("{incomplete"), "keep the original file for recovery");
		}
	}

	private static JSONObject readSettings(Path directory) throws Exception {
		return new JSONObject(Files.readString(directory.resolve("settings.json"), StandardCharsets.UTF_8));
	}

	private static void delete(Path path) {
		try {
			Files.deleteIfExists(path);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
