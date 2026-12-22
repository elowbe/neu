package com.loom.localmodels;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import com.loom.ModelStorage;

/** Models Neu's nodes keep in folders of their own rather than the Hugging Face cache. */
public final class ModelFolders {

	/** @param id what the node asks for, standing in for a repo */
	record Folder(String id, String name, Path path, String details) {
		Folder(String id, String name, Path path) { this(id, name, path, ""); }
	}

	private ModelFolders() {
	}

	/** A chosen model drive that is unplugged is simply left out. */
	static List<Folder> known() {
		List<Folder> folders = new ArrayList<>();
		try {
			folders.add(new Folder("openpose/coco", "OpenPose", openPoseDirectory()));
		} catch (IOException e) {
			// Its drive is unplugged.
		}
		addSeedVr(folders);
		try (var entries = Files.newDirectoryStream(ModelStorage.root().resolve("model-modules"))) {
			for (Path folder : entries) {
				String key = folder.getFileName().toString();
				if (!key.matches("[a-f0-9]{64}") || Files.isSymbolicLink(folder)) continue;
				try {
					Path receipt = folder.resolve("receipt.json");
					if (Files.size(receipt) > 2_000_000) continue;
					var models = new org.json.JSONObject(Files.readString(receipt)).getJSONObject("models");
					for (String ref : new java.util.TreeSet<>(models.keySet())) {
						if (!ref.matches("[a-f0-9]{64}")) continue;
						var model = models.getJSONObject(ref);
						folders.add(new Folder("model-modules/" + ref, model.getString("name"), folder,
								model.getString("device") + " · " + folder));
					}
				} catch (IOException | org.json.JSONException ignored) {
					// Ignore incomplete installs.
				}
			}
		} catch (IOException ignored) {
			// No completed model modules on this drive yet.
		}
		return folders;
	}

	/**
	 * Where OpenPose's weights live: {@code openpose/coco} in model storage, so they move
	 * with it.
	 *
	 * @throws IOException the chosen storage drive is unplugged
	 */
	public static Path openPoseDirectory() throws IOException {
		String override = System.getenv("OPENPOSE_MODELS_DIR");
		if (override != null && !override.isBlank()) {
			return Path.of(override);
		}
		return ModelStorage.root().resolve(Path.of("openpose", "coco"));
	}

	/** Where older versions kept OpenPose's weights: relative to the working directory. */
	public static Path legacyOpenPoseDirectory() {
		return Path.of("models", "openpose", "coco").toAbsolutePath();
	}

	/** SeedVR flattens "org/name" into one folder name per model. */
	private static void addSeedVr(List<Folder> folders) {
		Path models = Path.of(ModelStorage.installDirectory(), "seedvr_install", "models");
		if (!Files.isDirectory(models)) {
			return;
		}
		try (DirectoryStream<Path> entries = Files.newDirectoryStream(models, Files::isDirectory)) {
			for (Path model : entries) {
				String id = model.getFileName().toString().replaceFirst("_", "/");
				folders.add(new Folder(id, id.substring(id.indexOf('/') + 1), model));
			}
		} catch (IOException e) {
			System.err.println("[LocalModels] Could not read " + models + ": " + e.getMessage());
		}
	}

	/** Bytes on disk, or 0 if the folder isn't there. */
	static long size(Path folder) {
		if (!Files.isDirectory(folder)) {
			return 0;
		}
		try (Stream<Path> files = Files.walk(folder)) {
			return files.filter(Files::isRegularFile).mapToLong(ModelFolders::fileSize).sum();
		} catch (IOException | java.io.UncheckedIOException e) {
			return 0;
		}
	}

	private static long fileSize(Path file) {
		try {
			return Files.size(file);
		} catch (IOException e) {
			return 0;
		}
	}
}
