package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.event.KeyEvent;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.loom.ProjectResources;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.UiButtonNode;
import com.neoloom.gui.ProjectPanelDisplay;
import com.neoloom.project.NeuProject;

/** Exercise the editor's project dialogs and tab lifecycle without scanning nodes. */
public final class ProjectPanelLifecycleTest {
	private static final class Editor extends Neu {
		@Override public void createShortcuts() {}
		@Override public void refreshShortcutsAsync() {}

		void press(int key, char character) {
			processKeyEvent(new KeyEvent(this, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, key, character));
		}

		void chooseProject(File folder) {
			openProjectDialog();
			((NeoFileExplorerDisplay) Display.getFocused()).setDirectory(folder);
			press(KeyEvent.VK_ENTER, '\n');
		}
	}

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("jinteractive.renderer", "java2d");
		Path root = Files.createTempDirectory("neu-project-panel");
		System.setProperty("app.dir", root.toString());
		AppDirs.init("ProjectPanelLifecycleTest");
		Files.writeString(NeuFiles.settings().toPath(), """
				{"onboarding_prompted_v1":true,"project_panel_visible":"false","project_panel_width":"375"}
				""");
		Editor editor = new Editor();
		editor.setSize(1200, 760);
		try {
			editor.update(0.016f);
			check(editor.currentProject() == null, "Expected to start without a project");
			// Convert an existing folder so the test doesn't create a Git commit.
			File folder = new File(NeuFiles.projects(), "demo");
			Files.createDirectories(folder.toPath().resolve(".git"));
			editor.newProject();
			for (char c : "demo".toCharArray()) editor.press(KeyEvent.getExtendedKeyCodeForChar(c), c);
			editor.press(KeyEvent.VK_ENTER, '\n');
			editor.press(KeyEvent.VK_ENTER, '\n');
			checkOpen(editor, folder);

			var session = editor.projectSession();
			var graph = Neu.mainNodeGraph;
			editor.getProjectPanel().detach();
			editor.update(0.016f);
			checkOpen(editor, folder);
			check(editor.tabMenu.insetLeft == 375, "Tabs overlap the project panel");
			editor.getProjectPanel().detach();
			editor.chooseProject(folder);
			checkOpen(editor, folder);
			editor.getProjectPanel().destroy();
			editor.openProject(folder);
			checkOpen(editor, folder);
			check(editor.projectSession() == session && Neu.mainNodeGraph == graph, "Reopening replaced the workspace");
			CountDownLatch running = new CountDownLatch(1);
			session.query(git -> running.countDown(), error -> { throw new AssertionError(error); });
			check(running.await(5, TimeUnit.SECONDS), "Replacing the panel stopped the project worker");

			editor.closeTab(graph);
			NeuGraph draft = Neu.mainNodeGraph;
			draft.setBuildProfile(new BuildProfile("Draft", "", null, false, null));
			editor.openProject(folder);
			checkOpen(editor, folder);
			check(editor.openedGraphs.contains(draft) && draft.isUnsaved(), "Reopening discarded an unsaved tab");
			editor.toggleProjectPanel();
			check(!editor.getProjectPanel().isPanelVisible(), "The panel should still collapse on request");
			editor.openProject(folder);
			checkOpen(editor, folder);
			editor.toggleProjectPanel();
			editor.closeProject();
			check(editor.currentProject() == null && editor.getProjectPanel() == null && ProjectResources.root() == null,
					"Closing must clear the project, panel and resources");
			editor.chooseProject(folder);
			checkOpen(editor, folder);
			var beforeSwitch = editor.projectSession();
			NeuProject other = NeuProject.create(root.resolve("other").toFile(), "Other");
			File module = new File(other.srcDir(), "component.neu");
			Files.copy(other.mainFile().toPath(), module.toPath());
			editor.chooseProject(other.root());
			checkOpen(editor, other.root());
			check(editor.projectSession() != beforeSwitch, "Switching projects reused the old session");
			checkFileGestures(editor, module);
			checkRunningTabs(editor);
		} finally {
			editor.closeProject();
			editor.destroy();
			try (var paths = Files.walk(root)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
			}
		}
		System.out.println("Project panel lifecycle passed");
	}

	private static void checkRunningTabs(Editor editor) throws Exception {
		editor.createNewFile();
		NeuGraph background = Neu.mainNodeGraph;
		editor.createNewFile();
		NeuGraph active = Neu.mainNodeGraph;
		try {
			CountDownLatch ready = new CountDownLatch(2);
			CountDownLatch stopped = new CountDownLatch(2);
			for (NeuGraph tab : List.of(background, active)) {
				new UiButtonNode(tab.graph) {
					@Override public void setUIOutput(Display display) {
						super.setUIOutput(display);
						ready.countDown();
					}

					@Override public void execute() {
						super.execute();
						stopped.countDown();
					}
				};
				tab.update(editor, 0f);
				tab.execute();
			}
			check(ready.await(5, TimeUnit.SECONDS), "Both tabs should be running");
			Display button = background.graph.createdDisplays.getFirst();
			background.markSaved();
			editor.requestCloseTabs(List.of(background));
			check(background.isDestroyed() && !background.graph.isRunning && button.isDestroyed(),
					"Closing a background tab must stop its graph and remove its UI");
			check(Neu.mainNodeGraph == active && active.graph.isRunning, "Closing another tab stopped the active graph");
			editor.requestCloseTabs(List.of(active));
			editor.press(KeyEvent.VK_ESCAPE, (char) 27);
			check(!active.isDestroyed() && active.graph.isRunning, "Canceling close stopped the graph");
			editor.requestCloseTabs(List.of(active));
			editor.press(KeyEvent.VK_D, 'd');
			check(active.isDestroyed() && !active.graph.isRunning, "Discarding the active tab must stop its graph");
			check(stopped.await(5, TimeUnit.SECONDS), "Button workers outlived their tabs");
		} finally {
			background.graph.stop();
			active.graph.stop();
		}
	}

	private static void checkFileGestures(Editor editor, File module) throws Exception {
		CountDownLatch scanned = new CountDownLatch(1);
		editor.projectSession().query(git -> scanned.countDown(), error -> { throw new AssertionError(error); });
		check(scanned.await(5, TimeUnit.SECONDS), "Project scan did not finish");
		editor.update(0.016f);
		ProjectPanelDisplay panel = editor.getProjectPanel();
		var graphics = new BufferedImage(1200, 760, BufferedImage.TYPE_INT_RGB).createGraphics();
		try {
			editor.getCamera(0).size.set(editor.getWidth(), editor.getHeight());
			panel.getCamera().size.set(editor.getWidth(), editor.getHeight());
			editor.tabMenu.think(0.016f);
			panel.draw(graphics);
		} finally {
			graphics.dispose();
		}
		String key = "file:" + editor.currentProject().relativize(module);
		Vector2D row = fileRow(panel, key);
		var input = editor.getInputController();
		input.setManualMouseMode(true);
		input.setManualMousePosition(row.x, row.y);
		Display.setHovered(panel);
		NeuGraph graph = Neu.mainNodeGraph;
		int before = graph.graph.getNodeList().size();
		editor.onMouseDown(ButtonType.LEFT);
		editor.onMouseUp(ButtonType.LEFT);
		check(Neu.mainNodeGraph == graph && panel.isFocused() && key.equals(field(panel, "selectedFileKey")),
				"A click should select the row without opening it");

		// The second press can still become a drag, even within the double-click interval.
		editor.onMouseDown(ButtonType.LEFT);
		Display.setHovered(null);
		input.setManualMousePosition(710, 360);
		Vector2D drop = editor.getCamera(0).getWorldMouse();
		editor.onMouseUp(ButtonType.LEFT);
		check(Neu.mainNodeGraph == graph && graph.graph.getNodeList().size() == before + 1,
				"Dropping a graph should add one module to the active tab");
		var added = graph.graph.getNodeList().getLast();
		check(added instanceof ModuleNode && module.getAbsolutePath().equals(added.properties.getString("origin")),
				"The module must reference the dragged file");
		check(graph.displayOf(added).getBounds().position.distance(drop) < 0.01f, "Module missed the drop position");
		graph.undo();
		check(graph.graph.getNodeList().size() == before, "Undo should remove the module");

		Display.setHovered(panel);
		input.setManualMousePosition(row.x, row.y);
		editor.onMouseDown(ButtonType.LEFT);
		editor.onMouseUp(ButtonType.LEFT);
		check(Neu.mainNodeGraph == graph, "A drag should not count towards a double click");

		// Returning to the pressed row after a drag cancels it without opening the file.
		input.lmd = true;
		editor.onMouseDown(ButtonType.LEFT);
		input.setManualMousePosition(710, 360);
		panel.think(0.016f);
		input.setManualMousePosition(row.x, row.y);
		input.lmd = false;
		editor.onMouseUp(ButtonType.LEFT);
		check(Neu.mainNodeGraph == graph && graph.graph.getNodeList().size() == before, "Drag cancellation failed");

		editor.onMouseDown(ButtonType.LEFT);
		editor.onMouseUp(ButtonType.LEFT);
		check(Neu.mainNodeGraph == graph, "A canceled drag should not count towards a double click");
		editor.onMouseDown(ButtonType.LEFT);
		editor.onMouseUp(ButtonType.LEFT);
		check(module.equals(Neu.mainNodeGraph.file), "A double click should open the graph");
	}

	private static Vector2D fileRow(ProjectPanelDisplay panel, String key) throws Exception {
		for (Object hit : (List<?>) field(panel, "hits")) {
			if (key.equals(field(hit, "key"))) {
				Rectangle2D row = (Rectangle2D) field(hit, "rect");
				Vector2D center = new Vector2D(row.getCenterX(), row.getCenterY());
				return panel.getCamera().worldToScreen(panel.getBounds().position.add(center));
			}
		}
		throw new AssertionError("Missing file row " + key);
	}

	private static Object field(Object target, String name) throws Exception {
		var field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(target);
	}

	private static void checkOpen(Editor editor, File folder) {
		NeuProject project = editor.currentProject();
		check(project != null && project.root().equals(folder), "Wrong active project");
		check(project.mainFile().equals(Neu.mainNodeGraph.file), "Entry graph is not open");
		check(project.resDir().toPath().equals(ProjectResources.root()), "Wrong resource directory");
		ProjectPanelDisplay panel = editor.getProjectPanel();
		check(panel != null && panel.session() == editor.projectSession(), "Missing project panel or wrong session");
		check(panel.isPanelVisible() && panel.isEffectivelyVisible() && editor.containsDisplay(panel),
				"The active project must have a visible, attached panel");
		check(editor.getDisplays().stream().filter(d -> d instanceof ProjectPanelDisplay && !d.isDestroyed()).count() == 1,
				"Expected exactly one live panel");
		check(panel.panelWidth() == 375, "Opening lost the saved panel width");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
