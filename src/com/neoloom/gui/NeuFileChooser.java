package com.neoloom.gui;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

import com.jinteractive.gui.neo.NeoFileDialogDisplay;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.GraphicsPanel;
import com.neoloom.main.NeuFiles;

/** One-shot, asynchronous Neu pickers. The editor keeps rendering while a picker is open. */
public final class NeuFileChooser {
	private NeuFileChooser() {}

	private enum Mode { OPEN, MEDIA, SAVE, FOLDER, FILES, RESOURCES }

	public static void open(GraphicsPanel panel, String title, File start, Consumer<File> result, String... extensions) {
		show(panel, title, start, "Open", List.of(extensions), Mode.OPEN, false,
				files -> result.accept(files.get(0)), null);
	}

	public static void media(GraphicsPanel panel, String title, File start, Consumer<File> result) {
		show(panel, title, start, "Open", List.of(), Mode.MEDIA, false, files -> result.accept(files.get(0)), null);
	}

	public static void folder(GraphicsPanel panel, String title, File start, boolean hidden, Consumer<File> result) {
		show(panel, title, start, "Choose", List.of(), Mode.FOLDER, hidden,
				files -> result.accept(files.get(0)), null);
	}

	public static void save(GraphicsPanel panel, String title, File start, Consumer<File> result, String... extensions) {
		show(panel, title, start, "Save", List.of(extensions), Mode.SAVE, false,
				files -> result.accept(files.get(0)), null);
	}

	public static void multiple(GraphicsPanel panel, String title, File start, boolean folders,
			Consumer<List<File>> result, String... extensions) {
		show(panel, title, start, "Add", List.of(extensions), folders ? Mode.RESOURCES : Mode.FILES, false, result, null);
	}

	public static void graph(GraphicsPanel panel, String title, File start, List<String> extensions,
			boolean directory, Consumer<File> result) {
		show(panel, title, start, "Choose", extensions, directory ? Mode.FOLDER : Mode.OPEN, false,
				files -> result.accept(files.get(0)), () -> result.accept(null));
	}

	public static void importRecording(GraphicsPanel panel, File start, Consumer<File> result, Runnable cancel) {
		show(panel, "Import Magic Hand Recording", start, "Import", List.of("json"), Mode.OPEN, false,
				files -> result.accept(files.get(0)), cancel);
	}

	private static void show(GraphicsPanel panel, String title, File start, String action, List<String> extensions,
			Mode mode, boolean hidden, Consumer<List<File>> result, Runnable cancel) {
		boolean directory = mode == Mode.FOLDER;
		boolean folders = mode == Mode.RESOURCES;
		boolean multiple = mode == Mode.FILES || folders;
		File initial = start == null ? new File(System.getProperty("user.home")) : start.getAbsoluteFile();
		File root = initial.isDirectory() ? initial : initial.getParentFile();
		String hint = folders ? "Click to select files or folders. Double-click a folder to open it."
				: multiple ? "Click to select multiple files" : directory ? "Choose this folder or select a subfolder" : null;
		NeoFileDialogDisplay dialog = new NeoFileDialogDisplay(panel, panel.getCamera(panel.cameras.size() - 1),
				title, hint, root, action, extensions, directory);
		NeoFileExplorerDisplay explorer = dialog.explorer();
		explorer.addPlace("Projects", NeuFiles.projects());
		explorer.addPlace("Workflows", NeuFiles.workflows());
		explorer.addPlace("Data", NeuFiles.data());
		explorer.addPlace("Tools", NeuFiles.tools());
		explorer.setExistingOnly(mode != Mode.SAVE);
		explorer.setViewMode(false);
		if (mode == Mode.MEDIA) {
			explorer.addFileType("Images", "jpg", "jpeg", "png", "gif", "bmp");
			explorer.addFileType("Videos", "mp4", "avi", "mov", "mkv");
			explorer.addFileType("Audio", "wav", "ogg", "mp3", "mid", "midi");
		}
		if (hidden)
			explorer.setShowHidden(true);
		if (multiple)
			explorer.setMultipleSelection(folders);
		if (!directory && !multiple && !initial.isDirectory())
			explorer.setValue(initial);

		dialog.showOnce(multiple, result, cancel);
	}
}
