package com.neoloom.main;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.event.KeyEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.gui.Display;
import com.jinteractive.main.AppDirs;
import com.jinteractive.math.Vector2D;
import com.loom.ProjectResources;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageRole;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageState;
import com.neoloom.gui.McpAgentChatListener;
import com.neoloom.gui.NeuModal;
import com.neoloom.mcp.ClaudeConfigProfile;
import com.neoloom.project.NeuProject;

/** Headless editor lifecycle, using the real first frame and dialog key handling. */
class EditorSessionTest {
	@TempDir Path root;
	private Editor editor;

	private static final class Editor extends Neu {
		boolean closed;
		@Override public void createShortcuts() {}
		@Override public void refreshShortcutsAsync() {}
		@Override public void destroy() {
			closed = true;
			super.destroy();
		}

		void press(int key) {
			processKeyEvent(new KeyEvent(this, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), 0, key,
					KeyEvent.CHAR_UNDEFINED));
		}
	}

	@BeforeEach void setup() throws Exception {
		System.setProperty("app.dir", root.toString());
		System.setProperty("jinteractive.renderer", "java2d");
		AppDirs.init("EditorSessionTest");
		Files.writeString(NeuFiles.settings().toPath(), "{\"onboarding_prompted_v1\":true}");
		start();
	}

	private void start() {
		ProjectResources.setRoot(null);
		editor = new Editor();
		Neu.neu = editor;
		editor.exitOnClose = false;
		editor.setSize(1200, 760);
		editor.update(.016f);
	}

	private void restartAfterCrash() {
		// Dispose the test harness without sending a window-close request.
		editor.update(1f);
		editor.destroy();
		start();
		assertInstanceOf(NeuModal.class, Display.getFocused());
		editor.press(KeyEvent.VK_ENTER);
		editor.update(.016f);
	}

	private void choose(String label) throws Exception {
		NeuModal dialog = assertInstanceOf(NeuModal.class, Display.getFocused());
		var actions = NeuModal.class.getDeclaredField("actions");
		actions.setAccessible(true);
		int choice = List.of((String[]) actions.get(dialog)).indexOf(label);
		assertTrue(choice >= 0, label);
		var finish = NeuModal.class.getDeclaredMethod("finish", int.class);
		finish.setAccessible(true);
		finish.invoke(dialog, choice);
	}

	@AfterEach void cleanup() {
		if (!editor.closed) editor.destroy();
		ProjectResources.setRoot(null);
		Neu.neu = null;
	}

	private void changeProfile(String name) {
		Neu.mainNodeGraph.setBuildProfile(new BuildProfile(name, "", null, false, null));
	}

	@Test void exitChecksBackgroundTabsAndCancelLeavesThemOpen() throws Exception {
		changeProfile("Draft");
		editor.createNewFile();
		editor.onWindowClose();
		assertInstanceOf(NeuModal.class, Display.getFocused());
		editor.onWindowClose();
		editor.press(KeyEvent.VK_ESCAPE);
		assertFalse(editor.closed);
		assertEquals(2, editor.openedGraphs.size());
		assertTrue(editor.openedGraphs.getFirst().isUnsaved());
		editor.onWindowClose();
		editor.press(KeyEvent.VK_ENTER);
		assertTrue(editor.saveAsDialog.isShowing());
		editor.saveAsDialog.dismiss();
		assertFalse(editor.closed);
		assertEquals(2, editor.openedGraphs.size());
		assertTrue(editor.openedGraphs.getFirst().isUnsaved());
	}

	@Test void saveAllResumesAfterEachUntitledTab() throws Exception {
		Path saved = Files.writeString(root.resolve("saved.neu"), "{\"nodes\":[]}");
		changeProfile("First");
		editor.openFile(saved.toFile());
		changeProfile("Saved");
		editor.createNewFile();
		changeProfile("Second");
		editor.onWindowClose();
		editor.press(KeyEvent.VK_ENTER);
		for (String name : new String[] { "First", "Second" }) {
			assertFalse(editor.closed);
			assertTrue(editor.saveAsDialog.isShowing());
			editor.saveAsBrowser.setValue(root.resolve(name).toFile());
			editor.press(KeyEvent.VK_ENTER);
			String disk = Files.readString(root.resolve(name + ".neu"));
			assertEquals(name, BuildProfile.fromDocument(new JSONObject(disk)).appName());
		}
		assertTrue(editor.closed);
		assertEquals("Saved", BuildProfile.fromDocument(new JSONObject(Files.readString(saved))).appName());
		start();
		assertEquals(3, editor.openedGraphs.size());
		assertTrue(editor.openedGraphs.stream().noneMatch(NeuGraph::isUnsaved));
	}

	@Test void crashRestoresProjectViewsDraftsAndChatWithoutSavingOverTheOriginal() throws Exception {
		NeuProject project = NeuProject.create(root.resolve("demo").toFile(), "Demo");
		String original = Files.readString(Path.of("examples/hello.neu"));
		Files.writeString(project.mainFile().toPath(), original);
		editor.openProject(project.root());
		editor.update(.016f);
		var main = Neu.mainNodeGraph;
		main.displayOf(main.graph.getNodeList().getFirst()).getInput("input").setValue("Unwritten");
		editor.getAiChatDisplay().addMessage(MessageRole.USER, "Main question");
		editor.requestCameraView(new Vector2D(125, 340), .45f);
		editor.update(.016f);

		editor.createNewFile();
		editor.update(.016f);
		changeProfile("Draft");
		var draft = Neu.mainNodeGraph;
		editor.getAiChatDisplay().addMessage(MessageRole.USER, "Draft question");
		editor.getAiChatDisplay().setInputText("continue\nhere");
		Path other = Files.writeString(root.resolve("other.neu"), "{\"nodes\":[]}");
		editor.openFile(other.toFile());
		editor.update(.016f);
		editor.switchTab(draft);
		editor.update(.016f);
		restartAfterCrash();

		assertEquals(project.root(), editor.currentProject().root());
		assertEquals(3, editor.openedGraphs.size());
		assertSame(editor.openedGraphs.get(1), Neu.mainNodeGraph);
		assertNull(Neu.mainNodeGraph.file);
		assertTrue(Neu.mainNodeGraph.isUnsaved());
		assertEquals("Draft", Neu.mainNodeGraph.getBuildProfile().appName());
		assertEquals("continue\nhere", editor.getAiChatDisplay().getInputText());
		assertEquals("Draft question", editor.getAiChatDisplay().getMessages().getFirst().getContent());
		assertFalse(editor.openedGraphs.getLast().isUnsaved());
		assertEquals(other.toFile(), editor.openedGraphs.getLast().file);
		var recovered = editor.openedGraphs.getFirst();
		editor.switchTab(recovered);
		editor.update(.016f);
		assertEquals(project.mainFile(), recovered.file);
		assertTrue(recovered.isUnsaved());
		assertEquals("Unwritten", recovered.graph.getNodeList().getFirst().properties.getString("quick_input"));
		assertEquals(original, Files.readString(project.mainFile().toPath()));
		assertEquals(.45f, editor.getCamera().zoom);
		assertEquals(125, editor.getCamera().target.x);
		assertEquals("Main question", editor.getAiChatDisplay().getMessages().getFirst().getContent());
	}

	@Test void externalEditMakesARecoveredDocumentRequireSaveAs() throws Exception {
		Path file = Files.writeString(root.resolve("original.neu"), "{\"nodes\":[]}");
		editor.openFile(file.toFile());
		editor.getAiChatDisplay().addMessage(MessageRole.USER, "Original history");
		changeProfile("Recovered");
		String external = "{\"nodes\":[], \"external\":true}";
		Files.writeString(file, external);
		restartAfterCrash();
		assertNull(Neu.mainNodeGraph.file);
		assertTrue(Neu.mainNodeGraph.isUnsaved());
		assertEquals("Recovered", Neu.mainNodeGraph.getBuildProfile().appName());
		assertEquals("Original history", editor.getAiChatDisplay().getMessages().getFirst().getContent());
		assertEquals(external, Files.readString(file));
	}

	@Test void discardAtExitDoesNotBringBackUnsavedEditsOrRecoveryFiles() throws Exception {
		Path file = Files.writeString(root.resolve("original.neu"), "{\"nodes\":[]}");
		changeProfile("Discard me");
		editor.openFile(file.toFile());
		changeProfile("Also discard me");
		editor.update(1f);
		editor.onWindowClose();
		choose("Don't Save");
		assertTrue(editor.closed);
		start();
		assertEquals(1, editor.openedGraphs.size());
		assertEquals(file.toFile(), Neu.mainNodeGraph.file);
		assertFalse(Neu.mainNodeGraph.isUnsaved());
		assertEquals("", Neu.mainNodeGraph.getBuildProfile().appName());
		try (var files = Files.walk(root.resolve("sessions"))) {
			assertTrue(files.noneMatch(f -> f.toString().endsWith(".neu")));
		}
	}

	@Test void corruptedDraftDoesNotLoseItsSiblingOrGetOverwritten() throws Exception {
		changeProfile("Damaged");
		var damagedId = Neu.mainNodeGraph.tabId;
		editor.createNewFile();
		changeProfile("Intact");
		editor.update(1f);
		editor.destroy();
		Path copy = root.resolve("sessions/workspace-1").resolve(damagedId + ".neu");
		assertTrue(Files.isRegularFile(copy));
		Files.writeString(copy, "{broken");
		start();
		choose("Restore Tabs");
		editor.update(1f);
		assertEquals(1, editor.openedGraphs.size());
		assertEquals("Intact", Neu.mainNodeGraph.getBuildProfile().appName());
		assertTrue(Neu.mainNodeGraph.isUnsaved());
		assertEquals("{broken", Files.readString(copy));
	}

	@Test void onlyAnExplicitDiscardDeletesTheCrashedDraft() throws Exception {
		changeProfile("Keep");
		Path copies = root.resolve("sessions/workspace-1");
		Path first = copies.resolve(Neu.mainNodeGraph.tabId + ".neu");
		editor.update(1f);
		editor.destroy();
		start();
		editor.press(KeyEvent.VK_ESCAPE);
		editor.press(KeyEvent.VK_ENTER); // Dismiss the location of the retained copy.
		editor.update(1f);
		assertFalse(Neu.mainNodeGraph.isUnsaved());
		changeProfile("Discard");
		Path second = copies.resolve(Neu.mainNodeGraph.tabId + ".neu");
		editor.update(1f);
		editor.destroy();
		assertTrue(Files.exists(second));
		start();
		choose("Discard");
		editor.onWindowClose();
		assertFalse(Files.exists(second));
		assertEquals("Keep", BuildProfile.fromDocument(new JSONObject(Files.readString(first))).appName());
	}

	@Test void checkpointsDoNotReserializeUnchangedGraphsOrIncludeBenchmarkTabs() {
		var graph = new NeuGraph() {
			int snapshots;
			@Override public String getSaveString() {
				snapshots++;
				return super.getSaveString();
			}
		};
		editor.addTab(graph);
		editor.switchTab(graph);
		changeProfile("Draft");
		editor.update(1f);
		editor.getAiChatDisplay().addMessage(MessageRole.USER, "hello");
		editor.update(1f);
		assertEquals(1, graph.snapshots);
		NeuGraph transientTab = new NeuGraph();
		transientTab.setBenchmarkWorkspace(true);
		editor.addTab(transientTab);
		restartAfterCrash();
		assertEquals(2, editor.openedGraphs.size());
		assertEquals("Draft", Neu.mainNodeGraph.getBuildProfile().appName());
	}

	@Test void failedSaveAsRetainsTheUntitledGraphAndSubmodules() throws Exception {
		changeProfile("Draft");
		Path module = Submodules.file(Neu.mainNodeGraph, "nested").toPath();
		Files.createDirectories(module.getParent());
		Files.writeString(module, "{\"nodes\":[]}");
		Path invalid = Files.createDirectory(root.resolve("invalid.neu"));
		editor.onWindowClose();
		editor.press(KeyEvent.VK_ENTER);
		editor.saveAsBrowser.setValue(root.resolve("invalid"));
		editor.press(KeyEvent.VK_ENTER);
		choose("Replace");
		assertFalse(editor.closed);
		assertNull(Neu.mainNodeGraph.file);
		assertTrue(Neu.mainNodeGraph.isUnsaved());
		assertTrue(Files.isDirectory(invalid));
		assertTrue(Files.isRegularFile(module));
	}

	@Test void cleanRestartAndReopenRestoreTheRightHistoryAndClearReallyClearsIt() throws Exception {
		Path file = Files.writeString(root.resolve("first.neu"), "{\"nodes\":[]}");
		var attachment = Files.writeString(root.resolve("notes.txt"), "notes").toFile();
		editor.openFile(file.toFile());
		editor.update(.016f);
		var chat = editor.getAiChatDisplay();
		chat.getConversation().addMessage(MessageRole.USER, "Use these notes", List.of(attachment));
		chat.addMessage(MessageRole.ASSISTANT, "Got it");
		var listener = new McpAgentChatListener(chat.getConversation(), null);
		listener.onToolCall("inspect", "{}");
		listener.onToolResult("inspect", false, "preview");
		chat.setInputText("Then…");
		chat.attachFiles(List.of(attachment));
		var history = chat.exportMessages();
		editor.onWindowClose();
		assertTrue(editor.closed);
		start();
		chat = editor.getAiChatDisplay();
		assertEquals(file.toFile(), Neu.mainNodeGraph.file);
		assertTrue(history.similar(chat.exportMessages()));
		assertEquals(3, chat.getMessages().size());
		assertEquals("Then…", chat.getInputText());
		assertEquals(List.of(attachment), chat.getAttachments());
		editor.closeTab(Neu.mainNodeGraph);
		editor.update(.016f);
		assertTrue(chat.getMessages().isEmpty());
		editor.reopenClosedTab();
		editor.update(.016f);
		assertTrue(history.similar(chat.exportMessages()));
		chat.clearChat();
		editor.onWindowClose();
		start();
		assertTrue(editor.getAiChatDisplay().getMessages().isEmpty());
		assertTrue(editor.getAiChatDisplay().exportMessages().isEmpty());
	}

	@Test void interruptedConversationKeepsTheAccountAndPartialReplyButNoLiveRun() throws Exception {
		var chat = editor.getAiChatDisplay();
		var profile = new ClaudeConfigProfile("work", "Work", root.resolve("work").toString());
		chat.setClaudeConfigProfiles(List.of(profile));
		assertTrue(chat.setSelectedClaudeConfig(profile.id()));
		chat.togglePanel();
		editor.update(.1f);
		chat.takeFocus();
		chat.setCallback(null); // Claim the profile through a real send without starting an external CLI.
		chat.setInputText("first");
		editor.press(KeyEvent.VK_ENTER);
		assertTrue(chat.isClaudeConfigLocked());
		chat.addMessage(MessageRole.USER, "first");
		chat.getConversation().setRunning(true);
		chat.getConversation().addThinkingMessage("transient");
		String partial = chat.addStreamingMessage(MessageRole.ASSISTANT, "in progress");
		restartAfterCrash();
		chat = editor.getAiChatDisplay();
		chat.setClaudeConfigProfiles(List.of(profile));
		assertTrue(chat.isClaudeConfigLocked());
		assertEquals(profile.configDir(), chat.getSelectedClaudeConfigDir());
		assertFalse(chat.setSelectedClaudeConfig(ClaudeConfigProfile.DEFAULT.id()));
		assertFalse(chat.getConversation().isRunning());
		assertEquals(MessageState.CANCELLED, chat.getMessage(partial).getState());
		assertEquals("in progress", chat.getMessage(partial).getContent());
		assertEquals(2, chat.exportMessages().length());
		assertFalse(chat.exportMessages().toString().contains("transient"));
		chat.clearChat();
		assertTrue(chat.setSelectedClaudeConfig(ClaudeConfigProfile.DEFAULT.id()));
	}

	@Test void failedWriteAbortsExit() {
		changeProfile("Draft");
		Neu.mainNodeGraph.file = root.resolve("missing/graph.neu").toFile();
		editor.onWindowClose();
		editor.press(KeyEvent.VK_ENTER);
		assertFalse(editor.closed);
		assertTrue(Neu.mainNodeGraph.isUnsaved());
		assertInstanceOf(NeuModal.class, Display.getFocused());
	}

	@Test void openingPopulatedProjectDoesNotChangeTheEntryGraph() throws Exception {
		NeuProject project = NeuProject.create(root.resolve("demo").toFile(), "Demo");
		Path main = project.mainFile().toPath();
		String original = Files.readString(Path.of("examples/hello.neu"));
		Files.writeString(main, original);
		editor.openProject(project.root());
		NeuGraph tab = Neu.mainNodeGraph;
		assertFalse(tab.isUnsaved());
		editor.update(.016f);
		editor.update(2f);
		assertFalse(tab.isUnsaved());
		assertEquals(original, Files.readString(main));

		var text = tab.displayOf(tab.graph.getNodeList().getFirst()).getInput("input");
		text.setValue("Changed");
		assertTrue(tab.isUnsaved());
		text.setValue("Hello from Neu");
		assertFalse(tab.isUnsaved());
	}
}
