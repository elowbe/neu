package com.neoloom.main;

import java.awt.Desktop;
import java.io.File;
import java.nio.file.Path;
import java.util.Locale;

/** Opens folders and reveals files in the platform file manager. */
public final class FileBrowser {
	private FileBrowser() {
	}

	/** Opens {@code folder} in the file manager. */
	public static void openFolder(File folder) {
		if (folder == null) {
			return;
		}
		File target = folder.getAbsoluteFile();
		run(() -> {
			if (MacOSIntegration.isMacOS()) {
				new ProcessBuilder("open", target.getPath()).start();
			} else if (Desktop.isDesktopSupported()) {
				Desktop.getDesktop().open(target);
			}
		});
	}

	public static void openFolder(Path folder) {
		if (folder != null) {
			openFolder(folder.toFile());
		}
	}

	/** Shows {@code file} selected inside its parent folder. */
	public static void reveal(File file) {
		if (file == null) {
			return;
		}
		File target = file.getAbsoluteFile();
		run(() -> {
			if (MacOSIntegration.isMacOS()) {
				new ProcessBuilder("open", "-R", target.getPath()).start();
			} else if (isWindows()) {
				new ProcessBuilder("explorer.exe", "/select," + target.getPath()).start();
			} else if (Desktop.isDesktopSupported()
					&& Desktop.getDesktop().isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
				Desktop.getDesktop().browseFileDirectory(target);
			} else if (Desktop.isDesktopSupported() && target.getParentFile() != null) {
				Desktop.getDesktop().open(target.getParentFile());
			}
		});
	}

	/** Menu label for {@link #reveal(File)} on this platform. */
	public static String revealLabel() {
		if (MacOSIntegration.isMacOS()) {
			return "Show in Finder";
		}
		return isWindows() ? "Show in Explorer" : "Show in file manager";
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
	}

	private interface Action {
		void run() throws Exception;
	}

	private static void run(Action action) {
		Thread thread = new Thread(() -> {
			try {
				action.run();
			} catch (Exception e) {
				e.printStackTrace();
			}
		}, "file-browser");
		thread.setDaemon(true);
		thread.start();
	}
}
