package com.neoloom.main;

import java.io.File;
import java.io.IOException;

import com.jinteractive.main.AppDirs;
import com.loom.NeuDistribution;

/**
 * Every path Neu reads or writes on the user's behalf. All of it lives under a
 * single app folder named after this distribution
 * rather than the process working directory, which is the user's home folder
 * whenever Neu is launched from a bundle or a shortcut.
 *
 * <p>
 * The folder can be relocated at runtime -- see {@link #changeRoot(File,
 * boolean)}.
 */
public final class NeuFiles {

	public static final String APP_NAME = NeuDistribution.NAME;

	private NeuFiles() {
	}

	/** Only use Neu's selected data folder. The working directory may be an unrelated project. */
	public static void init() {
		AppDirs.init(APP_NAME);
	}

	public static File root() {
		return AppDirs.root();
	}

	public static File file(String... path) {
		return AppDirs.file(path);
	}

	public static File dir(String... path) {
		return AppDirs.dir(path);
	}

	public static File settings() {
		return AppDirs.file("settings.json");
	}

	public static File state() {
		return AppDirs.file(".state");
	}

	public static File keystore() {
		return AppDirs.file("keystore.jks");
	}

	public static File projects() {
		return AppDirs.dir("projects");
	}

	public static File data() {
		return AppDirs.dir("data");
	}

	public static File workflows() {
		return AppDirs.dir("workflows");
	}

	public static File tools() {
		return AppDirs.dir("tools");
	}

	/** Modules the agent builds for one .neu file; see {@link Submodules}. */
	public static File submodules() {
		return AppDirs.dir("submodules");
	}

	public static File customNodes() {
		return AppDirs.dir("custom_nodes");
	}

	public static File builds() {
		return AppDirs.dir("builds");
	}

	/** Neu's standard library: shared .neu modules that projects can opt into. */
	public static File library() {
		return AppDirs.dir("library");
	}

	/** Create the standard folder layout on first launch. */
	public static void createStandardFolders() {
		projects();
		customNodes();
		data();
		workflows();
		tools();
		submodules();
		library();
	}

	/**
	 * Move Neu's data folder somewhere else, e.g. a larger drive.
	 *
	 * @param newRoot        destination folder
	 * @param moveExistingData whether to carry the current contents over
	 */
	public static File changeRoot(File newRoot, boolean moveExistingData) throws IOException {
		File resolved = AppDirs.setRoot(newRoot, moveExistingData);
		createStandardFolders();
		return resolved;
	}

	public static boolean isCustomRoot() {
		return AppDirs.isCustomRoot();
	}

	public static File defaultRoot() {
		return AppDirs.defaultRoot();
	}
}
