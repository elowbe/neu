package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.event.KeyEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.AppDirs;
import com.loom.ProjectResources;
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
			editor.chooseProject(other.root());
			checkOpen(editor, other.root());
			check(editor.projectSession() != beforeSwitch, "Switching projects reused the old session");
		} finally {
			editor.closeProject();
			editor.destroy();
			try (var paths = Files.walk(root)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
			}
		}
		System.out.println("Project panel lifecycle passed");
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
