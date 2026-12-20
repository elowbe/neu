package com.jinteractive.main;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;

/**
 * Per-application data directory. Every app gets its own folder that holds
 * settings.json and all other user data, instead of scattering files into the
 * process working directory (which is the user's home folder when the app is
 * launched from a bundle or a desktop shortcut).
 *
 * <p>
 * Default locations:
 * <ul>
 * <li>macOS: {@code ~/Library/Application Support/<App>}</li>
 * <li>Windows: {@code %APPDATA%\<App>}</li>
 * <li>Linux/other: {@code $XDG_DATA_HOME/<app>} or
 * {@code ~/.local/share/<app>}</li>
 * </ul>
 *
 * <p>
 * The root can be moved anywhere (an external drive, for instance) with
 * {@link #setRoot(File, boolean)}. The chosen path is remembered in a small
 * pointer file that always lives in the default location, so the app can find
 * its data again on the next launch. A one-shot override is also available via
 * the {@code app.dir} system property or the {@code <APPNAME>_HOME} environment
 * variable.
 *
 * <p>
 * Usage: call {@link #init(String)} as the very first statement in
 * {@code main}, before anything touches a file.
 */
public final class AppDirs {

	/** Name of the pointer file kept in the default root. */
	private static final String LOCATION_FILE = "location.txt";

	private static volatile String appName;
	private static volatile File root;

	private AppDirs() {
	}

	// ---------------------------------------------------------------- lifecycle

	/**
	 * Bind this process to an application name and resolve its data root. Safe to
	 * call more than once with the same name; a different name re-resolves.
	 */
	public static synchronized void init(String name) {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("App name is required");
		}
		appName = name.trim();
		root = resolveRoot();
		root.mkdirs();
	}

	/**
	 * Bind to {@code name} only if no app name has been set yet. Lets shared
	 * library code supply a fallback without overriding the host application.
	 */
	public static synchronized void initIfAbsent(String name) {
		if (appName == null) {
			init(name);
		}
	}

	public static String appName() {
		ensureInitialized();
		return appName;
	}

	/**
	 * Whether an app name has been bound yet. Shared library code can use this to
	 * fall back to legacy behaviour instead of throwing when it happens to run
	 * inside a host that never called {@link #init(String)}.
	 */
	public static boolean isInitialized() {
		return appName != null;
	}

	private static void ensureInitialized() {
		if (appName == null) {
			throw new IllegalStateException(
					"AppDirs.init(appName) must be called before any app data path is resolved");
		}
	}

	// -------------------------------------------------------------------- paths

	/** The folder holding this app's settings and user data. */
	public static File root() {
		ensureInitialized();
		File r = root;
		if (r == null) {
			synchronized (AppDirs.class) {
				r = root = resolveRoot();
			}
		}
		if (!r.isDirectory()) {
			r.mkdirs();
		}
		return r;
	}

	/**
	 * Resolve a file inside the app root, creating its parent folders. Path
	 * segments may themselves contain separators.
	 */
	public static File file(String... path) {
		File f = resolve(path);
		File parent = f.getParentFile();
		if (parent != null && !parent.isDirectory()) {
			parent.mkdirs();
		}
		return f;
	}

	/** Resolve a folder inside the app root, creating it if missing. */
	public static File dir(String... path) {
		File f = resolve(path);
		if (!f.isDirectory()) {
			f.mkdirs();
		}
		return f;
	}

	/** Resolve a path inside the app root without creating anything. */
	public static File path(String... path) {
		return resolve(path);
	}

	private static File resolve(String... path) {
		File f = root();
		if (path != null) {
			for (String segment : path) {
				if (segment == null || segment.isEmpty()) {
					continue;
				}
				f = new File(f, segment);
			}
		}
		return f;
	}

	// ------------------------------------------------------------ root location

	/** The platform-standard location for this app, ignoring any override. */
	public static File defaultRoot() {
		ensureInitialized();
		String home = System.getProperty("user.home", ".");
		String os = System.getProperty("os.name", "").toLowerCase();
		if (os.contains("mac")) {
			return new File(new File(home, "Library/Application Support"), appName);
		}
		if (os.contains("win")) {
			String appData = System.getenv("APPDATA");
			if (appData != null && !appData.isBlank()) {
				return new File(appData, appName);
			}
			return new File(new File(home, "AppData/Roaming"), appName);
		}
		String xdg = System.getenv("XDG_DATA_HOME");
		String folder = appName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
		if (xdg != null && !xdg.isBlank()) {
			return new File(xdg, folder);
		}
		return new File(new File(home, ".local/share"), folder);
	}

	/** True when the data root has been pointed somewhere non-standard. */
	public static boolean isCustomRoot() {
		return !normalize(root()).equals(normalize(defaultRoot()));
	}

	private static File resolveRoot() {
		String override = System.getProperty("app.dir");
		if (override == null || override.isBlank()) {
			override = System.getenv(envVarName());
		}
		if (override != null && !override.isBlank()) {
			return normalize(new File(override));
		}
		File pointed = readPointer();
		if (pointed != null) {
			return pointed;
		}
		return normalize(defaultRoot());
	}

	private static String envVarName() {
		return appName.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_") + "_HOME";
	}

	private static File pointerFile() {
		return new File(defaultRoot(), LOCATION_FILE);
	}

	private static File readPointer() {
		File pointer = pointerFile();
		if (!pointer.isFile()) {
			return null;
		}
		try {
			String line = Files.readString(pointer.toPath(), StandardCharsets.UTF_8).trim();
			if (line.isEmpty()) {
				return null;
			}
			return normalize(new File(line));
		} catch (IOException e) {
			System.err.println("[AppDirs] Could not read " + pointer + ": " + e.getMessage());
			return null;
		}
	}

	/**
	 * Point the app at a different data folder, optionally carrying the existing
	 * contents over. The new location is remembered for future launches.
	 *
	 * @param newRoot     destination folder (created if missing)
	 * @param moveExisting when true, everything currently in the root is moved into
	 *                     {@code newRoot}
	 * @return the folder now in use
	 */
	public static synchronized File setRoot(File newRoot, boolean moveExisting) throws IOException {
		ensureInitialized();
		if (newRoot == null) {
			throw new IllegalArgumentException("Destination folder is required");
		}
		File target = normalize(newRoot);
		File current = normalize(root());
		if (target.equals(current)) {
			return current;
		}
		if (isInside(target, current)) {
			throw new IOException("The new data folder cannot be inside the current one");
		}
		if (!target.isDirectory() && !target.mkdirs()) {
			throw new IOException("Could not create " + target);
		}
		if (!target.canWrite()) {
			throw new IOException("No write access to " + target);
		}
		if (moveExisting && current.isDirectory()) {
			moveContents(current, target);
		}
		root = target;
		writePointer(target);
		return target;
	}

	/** Move the data root back to the platform-standard location. */
	public static File resetRoot(boolean moveExisting) throws IOException {
		return setRoot(defaultRoot(), moveExisting);
	}

	private static void writePointer(File target) throws IOException {
		File defaults = normalize(defaultRoot());
		if (target.equals(defaults)) {
			File pointer = pointerFile();
			if (pointer.isFile()) {
				pointer.delete();
			}
			return;
		}
		defaults.mkdirs();
		Files.writeString(pointerFile().toPath(), target.getAbsolutePath() + System.lineSeparator(),
				StandardCharsets.UTF_8);
	}

	// ------------------------------------------------------------- file moving

	private static void moveContents(File from, File to) throws IOException {
		File[] children = from.listFiles();
		if (children == null) {
			return;
		}
		for (File child : children) {
			File destination = new File(to, child.getName());
			if (destination.exists()) {
				System.err.println("[AppDirs] Keeping existing " + destination + ", left " + child + " in place");
				continue;
			}
			move(child.toPath(), destination.toPath());
		}
	}

	/** Rename when possible, otherwise copy across the volume boundary. */
	private static void move(Path source, Path destination) throws IOException {
		try {
			Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
			return;
		} catch (IOException retryWithCopy) {
			// Different filesystem, or a non-empty directory: fall through.
		}
		copyTree(source, destination);
		deleteTree(source);
	}

	private static void copyTree(Path source, Path destination) throws IOException {
		try {
			Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
				@Override
				public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) throws IOException {
					Files.createDirectories(destination.resolve(source.relativize(directory).toString()));
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
					Files.copy(file, destination.resolve(source.relativize(file).toString()),
							java.nio.file.LinkOption.NOFOLLOW_LINKS, StandardCopyOption.COPY_ATTRIBUTES);
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (UncheckedIOException e) {
			throw e.getCause();
		}
	}

	private static void deleteTree(Path target) throws IOException {
		Files.walkFileTree(target, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
				Files.delete(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
				if (failure != null) {
					throw failure;
				}
				Files.delete(directory);
				return FileVisitResult.CONTINUE;
			}
		});
	}

	// ------------------------------------------------------------------ helpers

	private static File normalize(File f) {
		try {
			return f.getCanonicalFile();
		} catch (IOException e) {
			return f.getAbsoluteFile();
		}
	}

	private static boolean isInside(File child, File parent) {
		File c = normalize(child);
		File p = normalize(parent);
		for (File cursor = c; cursor != null; cursor = cursor.getParentFile()) {
			if (cursor.equals(p)) {
				return true;
			}
		}
		return false;
	}
}
