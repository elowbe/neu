package com.neoloom.gui;

import org.junit.jupiter.api.Test;

import java.awt.EventQueue;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.HostDialogs;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.Camera;
import com.neoloom.main.Neu;

/** Exercises the same key dispatch as the editor without starting the graph or update services. */
public final class NativeDialogTest {
	private static final class Panel extends Neu {
		@Override public void init() {}
		void press(int code, int modifiers) {
			for (int id : new int[] {KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED})
				processKeyEvent(new KeyEvent(this, id, System.currentTimeMillis(), modifiers, code, KeyEvent.CHAR_UNDEFINED));
		}
	}

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		Path root = Files.createTempDirectory("neu-dialog-test");
		System.setProperty("app.dir", root.toString());
		AppDirs.init("NeuDialogTest");
		Panel panel = new Panel();
		panel.setSize(960, 660);
		while (panel.cameras.size() < 5)
			panel.cameras.add(new Camera(panel));
		File dir = Files.createDirectory(root.resolve("graphs")).toFile();
		File one = Files.createFile(dir.toPath().resolve("one.neu")).toFile();
		File two = Files.createFile(dir.toPath().resolve("two.neu")).toFile();
		File other = Files.createFile(dir.toPath().resolve("other.txt")).toFile();
		List<File> selected = new ArrayList<>();
		NeuFileChooser.multiple(panel, "Add Tools", dir, false, selected::addAll, "neu");
		panel.press(KeyEvent.VK_A, KeyEvent.CTRL_DOWN_MASK);
		panel.press(KeyEvent.VK_ENTER, 0);
		check(selected.size() == 2 && selected.containsAll(List.of(one, two)), "Select all must respect filters");

		NeuFileChooser.open(panel, "Open", dir, selected::add, "neu");
		NeoFileExplorerDisplay picker = (NeoFileExplorerDisplay) Display.getFocused();
		picker.setValue(other);
		panel.press(KeyEvent.VK_ENTER, 0);
		check(!picker.isDestroyed(), "Typing a name must not bypass the filter");
		picker.setValue(one);
		panel.press(KeyEvent.VK_ENTER, 0);
		check(picker.isDestroyed() && selected.getLast().equals(one), "Open must return the chosen file");

		NeuFileChooser.folder(panel, "Choose Folder", dir, true, selected::add);
		panel.press(KeyEvent.VK_ENTER, 0);
		check(selected.getLast().equals(dir), "Choose must allow the current directory");
		File output = new File(dir, "new.gif");
		NeuFileChooser.save(panel, "Save GIF", output, selected::add, "gif");
		panel.press(KeyEvent.VK_ESCAPE, 0);
		check(selected.size() == 4, "Cancel must not save");
		NeuFileChooser.save(panel, "Save GIF", output, selected::add, "gif");
		panel.press(KeyEvent.VK_ENTER, 0);
		check(selected.getLast().equals(output), "Save must allow a new path");

		List<String> export = new ArrayList<>();
		NeuModal.export(panel, dir, "test", "query", "first\nsecond",
				(file, query, thinking) -> export.addAll(List.of(file.getName(), query, thinking)), () -> {});
		var graphics = new BufferedImage(960, 660, BufferedImage.TYPE_INT_ARGB).createGraphics();
		try {
			Display.getFocused().draw(graphics);
		} finally {
			graphics.dispose();
		}
		panel.press(KeyEvent.VK_ENTER, 0);
		check(export.equals(List.of("test.json", "query", "first\nsecond")), "Export must preserve line breaks");
		List<Integer> answers = new ArrayList<>();
		NeuModal.choose(panel, "Install Update", "Continue?", answers::add, "Continue", "Cancel");
		panel.press(KeyEvent.VK_ESCAPE, 0);
		check(answers.equals(List.of(-1)), "Closing a confirmation must not approve it");
		check(HostDialogs.<Boolean>await(done -> done.accept(EventQueue.isDispatchThread())),
				"Graph workers must open dialogs on the event thread");
		EventQueue.invokeAndWait(() -> check(HostDialogs.<Boolean>await(done ->
				EventQueue.invokeLater(() -> done.accept(true))), "Event thread must process dialog responses"));
		System.out.println("Native dialog tests passed");
	}

	private static void check(boolean ok, String message) {
		if (!ok) throw new AssertionError(message);
	}
}
