package com.neoloom.project;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import com.jinteractive.main.FileTrees;
import com.neoloom.main.NeuFiles;

/**
 * Neu's standard library: a folder of reusable {@code .neu} modules shared by
 * every project. A project opts into a module by name; doing so copies the
 * module into the project's {@code lib/} folder, so the project stays
 * self-contained, builds anywhere and versions its dependencies in git.
 */
public final class StandardLibrary {
	/** One module as seen from a particular project. */
	public record Entry(String fileName, File source, boolean enabled, boolean presentInProject, boolean outdated) {
		public String displayName() {
			return fileName.replaceFirst("(?i)\\.neu$", "");
		}
	}

	private StandardLibrary() {
	}

	/** The shared library folder (created on demand). */
	public static File root() {
		return NeuFiles.library();
	}

	/**
	 * Whether {@code file} is a library module: a graph in the shared library
	 * folder, or one in a project's {@code lib/} folder. Paths only, so it is
	 * cheap enough to call while drawing (callers still cache per path).
	 */
	public static boolean isLibraryModule(File file) {
		if (file == null || !file.getName().toLowerCase(Locale.ROOT).endsWith(".neu")) {
			return false;
		}
		java.nio.file.Path path = file.toPath().toAbsolutePath().normalize();
		try {
			if (path.startsWith(root().toPath().toAbsolutePath().normalize())) {
				return true;
			}
		} catch (RuntimeException e) {
			// App folders not set up (headless runtime): only the project check applies.
		}
		// <project>/lib/... -- the parent chain contains a "lib" folder whose parent is a project.
		for (java.nio.file.Path dir = path.getParent(); dir != null && dir.getParent() != null; dir = dir.getParent()) {
			if (dir.getFileName() != null && dir.getFileName().toString().equals(NeuProject.LIB_DIR)
					&& NeuProject.isProject(dir.getParent().toFile())) {
				return true;
			}
		}
		return false;
	}

	/** Every module in the standard library, sorted by name. */
	public static List<File> modules() {
		File[] files = root().listFiles(file -> file.isFile() && !Files.isSymbolicLink(file.toPath())
				&& file.getName().toLowerCase(Locale.ROOT).endsWith(".neu"));
		if (files == null) {
			return List.of();
		}
		Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
		return List.of(files);
	}

	/**
	 * The library from {@code project}'s point of view, including modules the
	 * project uses that are no longer in the shared library.
	 */
	public static List<Entry> entries(NeuProject project) {
		List<Entry> entries = new ArrayList<>();
		List<String> seen = new ArrayList<>();
		for (File module : modules()) {
			String name = module.getName();
			seen.add(name);
			boolean enabled = project.libraries().contains(name);
			File local = new File(project.libDir(), name);
			boolean present = local.isFile();
			entries.add(new Entry(name, module, enabled, present, enabled && present && differs(module, local)));
		}
		for (String name : project.libraries()) {
			if (!seen.contains(name)) {
				File local = new File(project.libDir(), name);
				entries.add(new Entry(name, null, true, local.isFile(), false));
			}
		}
		return entries;
	}

	/**
	 * Adds a library module to the project (copying it into {@code lib/}) or
	 * removes it (deleting the copy). Saves {@code project.json}.
	 */
	public static void setEnabled(NeuProject project, String fileName, boolean enabled) throws IOException {
		if (!isModuleName(fileName)) throw new IOException("Invalid library module name: " + fileName);
		File local = FileTrees.resolveChild(project.root().toPath(), NeuProject.LIB_DIR + "/" + fileName).toFile();
		if (enabled) {
			File source = FileTrees.resolveChild(root().toPath(), fileName).toFile();
			if (!source.isFile()) {
				throw new IOException("'" + fileName + "' is not in the standard library");
			}
			Files.createDirectories(project.libDir().toPath());
			Files.copy(source.toPath(), local.toPath(), StandardCopyOption.REPLACE_EXISTING);
			Files.deleteIfExists(new File(project.libDir(), ".gitkeep").toPath());
		} else {
			Files.deleteIfExists(local.toPath());
		}
		project.setLibraryEnabled(fileName, enabled);
		project.save();
	}

	/** Replaces the project's copy with the current standard library version. */
	public static void update(NeuProject project, String fileName) throws IOException {
		setEnabled(project, fileName, true);
	}

	/** Copies a project module into the shared library so other projects can use it. */
	public static File publish(File module) throws IOException {
		Files.createDirectories(root().toPath());
		File target = new File(root(), module.getName());
		Files.copy(module.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
		return target;
	}

	static boolean isModuleName(String name) {
		return !name.contains("/") && !name.contains("\\") && !name.contains(":")
				&& name.toLowerCase(Locale.ROOT).endsWith(".neu");
	}

	private static boolean differs(File a, File b) {
		try {
			if (a.length() != b.length()) {
				return true;
			}
			return Files.mismatch(a.toPath(), b.toPath()) >= 0;
		} catch (IOException e) {
			return false;
		}
	}
}
