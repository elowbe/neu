package com.loom.localmodels;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.loom.ModelStorage;

/** Finds the models downloaded from Hugging Face, which is where Neu's own model nodes keep their weights. */
final class HuggingFaceCache {
	private static final String REPO_PREFIX = "models--";
	/** Below this a folder holds configs, not weights. */
	private static final long MIN_MODEL_BYTES = 1024L * 1024L;

	private HuggingFaceCache() {
	}

	/** Every cache in use. A chosen model drive that is unplugged is simply left out. */
	static List<Path> roots() {
		Set<Path> roots = new LinkedHashSet<>();
		String home = System.getenv("HF_HOME");
		if (home != null && !home.isBlank()) {
			roots.add(Path.of(home));
		}
		roots.add(Path.of(System.getProperty("user.home"), ".cache", "huggingface"));
		addStorageRoots(roots, ModelStorage.defaultRoot());
		try {
			addStorageRoots(roots, ModelStorage.root());
		} catch (IOException unplugged) {
			// Its models can't load anyway.
		}
		return new ArrayList<>(roots);
	}

	private static void addStorageRoots(Set<Path> roots, Path storage) {
		roots.add(storage.resolve("huggingface"));
		roots.add(storage.resolve("system-one/huggingface"));
		roots.add(storage.resolve("marigold/huggingface"));
	}

	/** Repo id to bytes on disk. A repo in two caches counts once, at its larger size. */
	static Map<String, Long> scan(List<Path> roots) {
		Map<String, Long> repos = new HashMap<>();
		for (Path root : roots) {
			Path hub = root.resolve("hub");
			if (!Files.isDirectory(hub)) {
				continue;
			}
			try (DirectoryStream<Path> folders = Files.newDirectoryStream(hub, REPO_PREFIX + "*")) {
				for (Path folder : folders) {
					long bytes = blobBytes(folder.resolve("blobs"));
					if (bytes >= MIN_MODEL_BYTES) {
						repos.merge(repoId(folder.getFileName().toString()), bytes, Math::max);
					}
				}
			} catch (IOException | SecurityException e) {
				System.err.println("[LocalModels] Could not read " + hub + ": " + e.getMessage());
			}
		}
		return repos;
	}

	/** "models--LiquidAI--LFM3-1.7B" is "LiquidAI/LFM3-1.7B". */
	static String repoId(String folderName) {
		return folderName.substring(REPO_PREFIX.length()).replace("--", "/");
	}

	/** Snapshots only link into blobs, so blobs alone is the true size. */
	private static long blobBytes(Path blobs) {
		if (!Files.isDirectory(blobs)) {
			return 0;
		}
		try (Stream<Path> files = Files.list(blobs)) {
			return files.filter(file -> !file.getFileName().toString().endsWith(".incomplete"))
					.mapToLong(HuggingFaceCache::size).sum();
		} catch (IOException e) {
			return 0;
		}
	}

	private static long size(Path file) {
		try {
			return Files.size(file);
		} catch (IOException e) {
			return 0;
		}
	}
}
