package com.loom;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Where downloaded AI model weights live: Neu's application data folder, or the
 * drive or folder chosen in Settings. Python environments stay in application
 * data; only weights follow this setting.
 */
public final class ModelStorage {
	public static final String SETTING = "models_directory";
	/** Created when a drive itself is selected, so models are not spread over its top level. */
	private static final String DRIVE_FOLDER = "Neu Models";
	/** Weight folders that move with the setting, relative to the storage root. */
	private static final List<String> WEIGHTS = List.of("system-one/huggingface", "marigold/huggingface",
			"huggingface", "torch", "openpose", "model-modules");

	private static volatile String moveStatus = "";
	private static volatile boolean moving;

	private ModelStorage() {
	}

	/** The chosen location, or an empty string when models use application data. */
	public static String configuredDirectory() {
		return LoomSettings.loadOrCreate().optString(SETTING, "").trim();
	}

	public static boolean isCustom() {
		return !configuredDirectory().isEmpty();
	}

	public static Path defaultRoot() {
		return NeuDistribution.dataDirectory("models").toAbsolutePath();
	}

	/**
	 * The storage root. A chosen location that is missing is an error instead of
	 * being recreated, so an unplugged drive cannot silently fill the system disk.
	 */
	public static Path root() throws IOException {
		String configured = configuredDirectory();
		if (configured.isEmpty()) {
			return defaultRoot();
		}
		Path root = Path.of(configured);
		if (!Files.isDirectory(root)) {
			throw new IOException("Model storage is unavailable: " + root
					+ ". Connect the drive, or change Model Storage in Settings");
		}
		return root;
	}

	/** A folder inside the storage root, created if missing. */
	public static Path dir(String first, String... more) throws IOException {
		Path path = root().resolve(Path.of(first, more));
		Files.createDirectories(path);
		return path;
	}

	/**
	 * Points a Python process's model caches at the chosen location. Without a
	 * chosen location the process keeps its usual caches. An unavailable location
	 * only warns, because the process may not use models at all.
	 */
	public static void configure(ProcessBuilder builder) {
		if (!isCustom()) {
			return;
		}
		try {
			Map<String, String> environment = builder.environment();
			Path huggingFace = dir("huggingface");
			Path torch = dir("torch");
			// A login is not a model, so gated models such as SAM 3 keep finding it.
			environment.putIfAbsent("HF_TOKEN_PATH", huggingFaceLogin(environment).toString());
			environment.put("HF_HOME", huggingFace.toString());
			environment.put("TORCH_HOME", torch.toString());
		} catch (IOException e) {
			System.err.println("[ModelStorage] " + e.getMessage());
		}
	}

	/** Where Hugging Face keeps the login when HF_HOME is left alone. */
	static Path huggingFaceLogin(Map<String, String> environment) {
		String home = environment.get("HF_HOME");
		if (home == null || home.isBlank()) {
			String cache = environment.get("XDG_CACHE_HOME");
			Path base = cache == null || cache.isBlank() ? Path.of(System.getProperty("user.home"), ".cache")
					: Path.of(cache);
			return base.resolve("huggingface").resolve("token");
		}
		return Path.of(home, "token");
	}

	/** Default folder for nodes that install a model into a folder of their own. */
	public static String installDirectory() {
		String configured = configuredDirectory();
		return !configured.isEmpty() && Files.isDirectory(Path.of(configured)) ? configured
				: System.getProperty("user.home");
	}

	/** The folder to use for a selection: the selection itself, or a subfolder of a whole drive. */
	public static Path resolveSelection(Path selected) throws IOException {
		Path path = selected.toAbsolutePath().normalize();
		Path parent = path.getParent();
		boolean drive = parent == null || !Files.getFileStore(path).equals(Files.getFileStore(parent));
		return drive ? path.resolve(DRIVE_FOLDER) : path;
	}

	public static String moveStatus() {
		return moveStatus;
	}

	public static boolean isMoving() {
		return moving;
	}

	/**
	 * Changes the storage location; null selects application data. Weights are
	 * copied before the setting changes and deleted only afterwards, so a failed or
	 * interrupted move leaves everything usable where it was.
	 */
	public static synchronized void relocate(Path target, boolean moveExisting) throws IOException {
		com.loom.modelmodules.ModelRuntime.beforeMove();
		moving = true;
		try {
			Path destination = target == null ? defaultRoot() : target.toAbsolutePath().normalize();
			Files.createDirectories(destination);
			if (!Files.isWritable(destination)) {
				throw new IOException("No write access to " + destination);
			}
			List<Path> moved = new ArrayList<>();
			if (moveExisting) {
				Path source = root();
				if (!source.equals(destination)) {
					if (destination.startsWith(source) || source.startsWith(destination)) {
						throw new IOException("The new location cannot contain, or be inside, the current one");
					}
					moved.addAll(copyWeights(source, destination));
				}
			}
			LoomSettings.updateAndApply(settings -> {
				if (target == null) {
					settings.remove(SETTING);
				} else {
					settings.put(SETTING, destination.toString());
				}
				return settings;
			});
			for (Path folder : moved) {
				delete(folder);
			}
			moveStatus = moved.isEmpty() ? "" : "Models moved to " + destination;
		} catch (IOException | RuntimeException e) {
			moveStatus = "Could not move models, so they stayed where they were: " + e.getMessage();
			throw e;
		} finally {
			moving = false;
		}
	}

	private static List<Path> copyWeights(Path source, Path destination) throws IOException {
		List<Path> folders = new ArrayList<>();
		long total = 0;
		for (String weights : WEIGHTS) {
			Path folder = source.resolve(weights);
			if (Files.isDirectory(folder)) {
				folders.add(folder);
				total += size(folder);
			}
		}
		File store = destination.toFile();
		if (total > store.getUsableSpace()) {
			throw new IOException("It needs " + gigabytes(total) + " but " + store + " has "
					+ gigabytes(store.getUsableSpace()) + " free");
		}
		AtomicLong copied = new AtomicLong();
		for (Path folder : folders) {
			copy(folder, destination.resolve(source.relativize(folder)), copied, total);
		}
		return folders;
	}

	private static long size(Path folder) throws IOException {
		try (var paths = Files.walk(folder)) {
			return paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
					.mapToLong(path -> path.toFile().length()).sum();
		}
	}

	/** Copies a tree, keeping symlinks as links: Hugging Face caches depend on them. */
	private static void copy(Path source, Path target, AtomicLong copied, long total) throws IOException {
		Files.walkFileTree(source, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
				Files.createDirectories(target.resolve(source.relativize(directory)));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
				Files.copy(file, target.resolve(source.relativize(file)), StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS);
				long done = attributes.isRegularFile() ? copied.addAndGet(attributes.size()) : copied.get();
				moveStatus = "Moving models: " + gigabytes(done) + " of " + gigabytes(total);
				return FileVisitResult.CONTINUE;
			}
		});
	}

	private static void delete(Path folder) {
		try (var paths = Files.walk(folder)) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		} catch (IOException e) {
			System.err.println("[ModelStorage] Could not remove " + folder + ": " + e.getMessage());
		}
	}

	private static String gigabytes(long bytes) {
		return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9);
	}
}
