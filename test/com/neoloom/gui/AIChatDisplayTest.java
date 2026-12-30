package com.neoloom.gui;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.mcp.AgentTodos;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageRole;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageState;
import com.neoloom.gui.AIChatDisplay.ChatViewport;

/**
 * Renders the AI chat panel headlessly and checks its layout invariants: the
 * scroll range ends exactly at the last message no matter how many there are,
 * the composer grows with its text, and @project mentions resolve and expand.
 */
public final class AIChatDisplayTest {
	private static final int WIDTH = 625;
	private static final int HEIGHT = 900;


	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-chat-test-data-").toString());
		AppDirs.init("AIChatDisplayTest");
		Path projects = com.neoloom.main.NeuFiles.projects().toPath();
		Files.createDirectories(projects.resolve("util"));
		Files.writeString(projects.resolve("util/join-words.neu"), "{\"nodes\": []}");
		Files.writeString(projects.resolve("3d tests.neu"), "{\"nodes\": []}");
		Files.writeString(projects.resolve("image-edit.neu"), "{\"nodes\": []}");

		checkMentions();

		GraphicsPanel panel = createPanel();
		AIChatDisplay chat = new AIChatDisplay(panel, "", WIDTH, HEIGHT, com.jinteractive.main.Fonts.FONT);
		checkPanelSlide(chat);
		checkModelLabels(chat);
		checkSubagentPicker(chat);
		checkSubagentLogs(chat);
		ChatViewport view = (ChatViewport) get(chat, "view");
		checkLogScrolling(panel, chat, view);
		Display.setFocused(chat);
		checkChecklist(panel, chat, view);
		checkUndoNewChat(panel, chat);

		render(chat, null);

		// Overscroll: the gap below the last message must not grow with the message count.
		// Too few messages to scroll: nothing to scroll, content starts at the top.
		chat.clearChat();
		fill(chat, 3);
		render(chat, null);
		check(view.maxScrollOffset == 0, "short chats do not scroll");
		int expectedGap = -1;
		for (int count : new int[] { 40, 120, 300 }) {
			chat.clearChat();
			fill(chat, count);
			render(chat, null);
			render(chat, null);
			int gap = gapBelowLastMessage(chat);
			check(gap >= 0, "last message is visible at the bottom (" + count + " messages, gap " + gap + ")");
			if (expectedGap < 0) {
				expectedGap = gap;
			}
			check(gap == expectedGap,
					"gap below the last message is constant: " + gap + " with " + count + " vs " + expectedGap);
			int max = view.maxScrollOffset;
			Rectangle area = view.area;
			List<?> boxes = (List<?>) get(chat, "frameBoxes");
			Rectangle first = boxBounds(boxes.get(0));
			Rectangle last = boxBounds(boxes.get(boxes.size() - 1));
			int contentSpan = (last.y + last.height) - first.y;
			// Content plus top and bottom padding equals the visible area plus the scroll range.
			check(Math.abs(contentSpan + 12 + gap - (area.height + max)) <= 1,
					"scroll range matches content (" + count + " messages)");
		}
		System.out.println("gap below last message: " + expectedGap + "px for 40, 120 and 300 messages");
		render(chat, null);

		// Scrolling up leaves follow mode; new output then shows the pill instead of jumping.
		view.scrollBy(-view.maxScrollOffset);
		for (int i = 0; i < 120 && view.scrollPos >= 1f; i++) {
			Thread.sleep(16); // the scroll eases in real time
			render(chat, null);
		}
		check(view.scrollPos < 1f, "scrolled to the top");
		chat.getConversation().addMessage(MessageRole.ASSISTANT, "More output while reading.");
		render(chat, null);
		check(view.scrollPos < 1f, "new output does not yank the view");
		check(view.unreadBelow, "new output raises the unread pill");
		chat.scrollToBottom();
		render(chat, null);
		check(gapBelowLastMessage(chat) == expectedGap, "scrollToBottom returns to the latest message");

		// Composer: grows with its text, then stops growing.
		chat.clearChat();
		fill(chat, 20);
		render(chat, null);
		int oneLine = ((Rectangle) get(chat, "composerRect")).height;
		type(panel, chat, "A long request ".repeat(12));
		render(chat, null);
		int grown = ((Rectangle) get(chat, "composerRect")).height;
		check(grown > oneLine, "composer grows with wrapped text (" + oneLine + " -> " + grown + ")");
		chat.setInputText("line\n".repeat(30));
		render(chat, null);
		int capped = ((Rectangle) get(chat, "composerRect")).height;
		check(capped > grown && capped < 300, "composer height is capped (" + capped + ")");
		check((int) get(chat, "maxInputScrollOffset") > 0, "capped composer scrolls");
		check(gapBelowLastMessage(chat) == expectedGap, "chat area shrinks without overscrolling");

		// @ mentions: suggestions, insertion as a badge token, atomic delete, undo.
		chat.setInputText("");
		type(panel, chat, "Use @join");
		render(chat, null);
		check((boolean) get(chat, "suggestionsOpen"), "typing @ opens project suggestions");
		press(panel, chat, KeyEvent.VK_ENTER, 0);
		check(chat.getInputText().equals("Use @util/join-words "), "Enter inserts the mention: " + chat.getInputText());
		check(!(boolean) get(chat, "suggestionsOpen"), "popup closes after inserting");
		type(panel, chat, "and @3d");
		press(panel, chat, KeyEvent.VK_TAB, 0);
		check(chat.getInputText().equals("Use @util/join-words and @\"3d tests\" "),
				"paths with spaces are quoted: " + chat.getInputText());
		render(chat, null);
		press(panel, chat, KeyEvent.VK_BACK_SPACE, 0); // the space
		press(panel, chat, KeyEvent.VK_BACK_SPACE, 0); // the whole mention
		check(chat.getInputText().equals("Use @util/join-words and "), "backspace removes a mention whole: "
				+ chat.getInputText());
		int shortcut = Settings.isMac() ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
		press(panel, chat, KeyEvent.VK_Z, shortcut);
		check(chat.getInputText().startsWith("Use @util/join-words and @\"3d tests\""), "undo restores the mention: "
				+ chat.getInputText());
		press(panel, chat, KeyEvent.VK_ESCAPE, 0);
		check(chat.getInputText().isEmpty(), "Esc clears the input");

		// Slash commands: popup, Esc dismiss, and Enter runs the command.
		type(panel, chat, "/he");
		check((boolean) get(chat, "suggestionsOpen"), "typing / opens commands");
		int before = chat.getMessages().size();
		press(panel, chat, KeyEvent.VK_ENTER, 0);
		check(chat.getMessages().size() == before + 1, "/help adds tips");
		check(chat.getInputText().isEmpty(), "running a command clears the input");

		// History: Up recalls sent messages in order (it used to always show the latest).
		chat.setMessageHistory(List.of("first", "second", "third"));
		press(panel, chat, KeyEvent.VK_UP, 0);
		press(panel, chat, KeyEvent.VK_UP, 0);
		check(chat.getInputText().equals("second"), "Up walks back through history: " + chat.getInputText());
		press(panel, chat, KeyEvent.VK_DOWN, 0);
		check(chat.getInputText().equals("third"), "Down walks forward");
		chat.clearInput();

		// The agent sees where mentioned projects are; the chat keeps the message as typed.
		String expanded = chat.expandFileMentions("Add @util/join-words here");
		check(expanded.startsWith("Add @util/join-words here") && expanded.contains("join-words.neu"),
				"expansion appends the file location");
		chat.getConversation().addMessage(MessageRole.USER, "Use @\"3d tests\" please");
		String exported = chat.exportMessages().toString();
		check(exported.contains("3d tests.neu"), "history sent to the agent includes mention paths");

		// Mouse: clicking a tool row expands it.
		chat.clearChat();
		String tool = chat.getConversation().addStreamingMessage(MessageRole.SYSTEM,
				"Tool: mcp__neu__run_magichand\n{\"script\": \"createnode Text\"}");
		chat.getConversation().setMessageState(tool, MessageState.COMPLETE);
		render(chat, null);
		List<?> boxes = (List<?>) get(chat, "frameBoxes");
		Rectangle row = boxBounds(boxes.get(0));
		int before2 = row.height;
		clickAt(chat, row.x + 40, row.y + 5);
		render(chat, null);
		boxes = (List<?>) get(chat, "frameBoxes");
		check(boxBounds(boxes.get(0)).height > before2, "clicking a tool row expands it");

		// A long final result must expose its first fields without losing its header.
		chat.clearChat();
		fill(chat, 20);
		McpAgentChatListener listener = new McpAgentChatListener(chat.getConversation(), null);
		listener.onToolCall("inspect", "{\"id\":1}");
		listener.onToolResult("inspect", false, new org.json.JSONArray(java.util.Collections.nCopies(60, "item")).toString());
		render(chat, null);
		Rectangle header = boxBounds(((List<?>) get(chat, "frameBoxes")).getLast());
		float start = view.scrollPos;
		clickAt(chat, header.x + 40, header.y + 5);
		render(chat, null);
		check(view.scrollTarget > start && view.scrollTarget - start <= header.y - view.area.y,
				"expanding at the bottom scrolls the first items into view and keeps the header");
		check(!chat.exportMessages().toString().contains("Tool: inspect"), "tool output stays out of model context");

		checkSnips(panel, chat);
		checkWebp(chat, projects);

		// Screenshots of the other states, for eyeballing.
		chat.clearInput();
		fill(chat, 4);
		chat.getConversation().addErrorMessage("The Codex CLI hit its usage limit. Pick a different model above.");
		chat.getConversation().addConfirmMessage("Apply these changes to the graph?", confirmed -> {
		});
		String running = chat.getConversation().addStreamingMessage(MessageRole.SYSTEM,
				"Tool: mcp__neu__run_graph\n{\"timeout_seconds\": 60}");
		chat.getConversation().setRunning(true);
		chat.scrollToBottom();
		render(chat, null);
		type(panel, chat, "Compare with @");
		render(chat, null);
		chat.getConversation().setMessageState(running, MessageState.COMPLETE);
		chat.getConversation().setRunning(false);
		System.out.println("AIChatDisplayTest passed");

	}

	private static void checkChecklist(GraphicsPanel panel, AIChatDisplay chat, ChatViewport view) throws Exception {
		var original = chat.getConversation();
		var conversation = chat.newConversation();
		chat.setConversation(conversation);
		conversation.addMessage(MessageRole.USER, "Build an image resizing graph with a preview.");
		conversation.setRunning(true);
		var listener = new McpAgentChatListener(conversation, null);
		render(chat, null);
		Rectangle composer = new Rectangle((Rectangle) get(chat, "composerRect"));
		int originalHeight = view.area.height;
		AgentTodos todos = listener.todos();
		JSONArray items = new JSONArray(List.of("Read the graph", "Add image input", "Connect resize node",
				"Show preview", "Test image output"));
		JSONObject update = new JSONObject().put("items", items).put("completed", 2);
		listener.onToolCall(AgentTodos.TOOL, update.toString());
		listener.onToolResult(AgentTodos.TOOL, false, todos.update(update).text());
		check(chat.getMessages().size() == 1, "checklist updates stay out of the transcript");
		BufferedImage folded = render(chat, null);
		Rectangle bar = new Rectangle(conversation.checklist.bounds);
		Rectangle user = boxBounds(((List<?>) get(chat, "frameBoxes")).getFirst());
		checkBlackPadding(folded, user, "submitted message");
		checkBlackPadding(folded, bar, "collapsed checklist");
		checkBlackPadding(folded, composer, "composer");
		check(conversation.checklist.summary(true).equals("Connect resize node"), "collapsed bar names the current task");
		check(bar.height > 0 && bar.height < 50 && view.area.height < originalHeight, "collapsed by default");
		check(bar.y >= view.area.getMaxY() && bar.getMaxY() < composer.y, "bar between history and input");
		Display.setHovered(chat);
		chat.onMouseDown(new Vector2D(chat.bounds.getX() + bar.getCenterX(), chat.bounds.getY() + bar.getCenterY()),
				ButtonType.LEFT);
		Display.setHovered(null);
		BufferedImage open = render(chat, null);
		Rectangle expanded = new Rectangle(conversation.checklist.bounds);
		checkBlackPadding(open, expanded, "expanded checklist");
		check(open.getRGB(expanded.x + expanded.width / 4, expanded.y + 32) == NeuUI.accent().getRGB(),
				"active checklist progress uses the Neu accent");
		check(conversation.checklist.summary(true).equals("2 of 5 tasks complete"), "expanded header counts completed tasks");
		check(expanded.height > bar.height + 20 * items.length(), "click reveals all rows");
		check(composer.equals(get(chat, "composerRect")), "expansion leaves the input pinned");

		chat.setConversation(chat.newConversation());
		todos.update(new JSONObject().put("completed", 3));
		render(chat, null);
		check(view.area.height == originalHeight, "background progress stays in its tab");
		chat.setConversation(conversation);
		render(chat, null);
		check(conversation.checklist.bounds.equals(expanded), "updates preserve expansion across tab switches");
		chat.resize(440, 400);
		chat.setInputText("one\ntwo\nthree\nfour");
		render(chat, null);
		check(conversation.checklist.bounds.height > bar.height && view.area.getMaxY() <= conversation.checklist.bounds.y,
				"short panels leave room for history and a scrollable checklist");
		chat.setInputText("A long draft\n".repeat(12));
		for (int i = 0; i < 10; i++) conversation.draftImages.add(new File("sample-" + i + ".txt"));
		render(chat, null);
		check(conversation.checklist.bounds.height > bar.height && view.area.getMaxY() <= conversation.checklist.bounds.y,
				"a long draft and attachments still leave room for the checklist");
		conversation.draftImages.clear();
		chat.resize(WIDTH, HEIGHT);
		chat.clearInput();
		int command = Settings.isMac() ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
		press(panel, chat, KeyEvent.VK_J, command | InputEvent.SHIFT_DOWN_MASK);
		listener.abort(MessageState.CANCELLED);
		conversation.setRunning(false);
		render(chat, null);
		check(conversation.checklist.summary(false).equals("3 of 5 tasks complete"), "a stopped run has no current task");
		check(conversation.checklist.bounds.equals(bar) && todos.snapshot().completed() == 3,
				"keyboard collapses checklist and stopping preserves partial progress");
		chat.clearChat();
		render(chat, null);
		check(view.area.height == originalHeight, "clearing the chat removes the checklist");
		chat.undoNewChat();
		check(conversation.checklist.todos == todos, "undo restores the checklist");
		conversation.setRunning(true);
		check(conversation.checklist.todos.snapshot() == null, "a new run starts fresh");
		conversation.checklist.todos.update(update.put("completed", items.length()));
		conversation.setRunning(false);
		render(chat, null);
		check(conversation.checklist.bounds.equals(bar), "a new checklist starts collapsed");
		check(conversation.checklist.summary(false).equals("All tasks complete"), "last update completes the checklist");
		chat.setConversation(original);
	}

	private static void checkPanelSlide(AIChatDisplay chat) {
		float dt = 1f / 60f;
		int right = WIDTH - 1;
		chat.placePanel(right, 0, dt);
		check(!chat.visible && chat.occupiedWidth() == 0, "agent starts hidden");
		chat.togglePanel();
		chat.placePanel(right, 0, dt);
		int first = chat.occupiedWidth();
		check(chat.visible && first == Math.round(NeuUI.damp(0, WIDTH, 18f, dt)), "agent uses project slide speed");
		check(chat.bounds.position.x == WIDTH - first && chat.bounds.getWidth() == WIDTH,
				"chat moves without reflowing");
		Display.setFocused(chat);
		chat.setInputText("draft");
		chat.togglePanel();
		check(!chat.isFocused() && chat.getInputText().equals("draft"), "closing releases focus and keeps the draft");
		chat.placePanel(right, 0, dt);
		check(chat.visible && chat.occupiedWidth() > 0 && chat.occupiedWidth() < first, "reverse mid-slide");
		for (int i = 0; i < 40; i++) chat.placePanel(right, 0, dt);
		check(!chat.visible && chat.occupiedWidth() == 0, "fully closed agent takes no space");
		chat.togglePanel();
		for (int i = 0; i < 40; i++) chat.placePanel(right, 0, dt);
		check(chat.visible && chat.occupiedWidth() == WIDTH, "agent settles fully open");
		check(chat.getInputText().equals("draft"), "reopening restores the draft");
		chat.clearInput();
		chat.resize(WIDTH - 50, HEIGHT);
		chat.placePanel(right, 0, dt);
		check(chat.occupiedWidth() == WIDTH - 50, "open panel tracks resize immediately");
		chat.resize(WIDTH, HEIGHT);
		chat.placePanel(right, 0, dt);
	}

	private static void checkModelLabels(AIChatDisplay chat) {
		check(AIChatDisplay.modelDisplayName("openai:gpt-6.3-astra").equals("Astra 6.3"), "OpenAI decimal version");
		check(AIChatDisplay.modelDisplayName("openai:gpt-6-sol").equals("Sol 6"), "OpenAI major version");
		check(chat.getAvailableModels().contains("anthropic:claude-opus-5-6"), "Opus 5.6 is selectable");
		check(chat.getAvailableModels().contains("anthropic:claude-sonnet-5-6"), "Sonnet 5.6 is selectable");
		check(AIChatDisplay.modelDisplayName("anthropic:claude-opus-5-6").equals("Opus 5.6"), "Opus 5.6 label");
		check(AIChatDisplay.modelDisplayName("anthropic:claude-sonnet-5-6").equals("Sonnet 5.6"), "Sonnet 5.6 label");
		check(AIChatDisplay.modelDisplayName("anthropic:claude-opus-5-5").equals("Opus 5.5"), "Claude decimal version");
		check(AIChatDisplay.modelDisplayName("anthropic:claude-sonnet-5").equals("Sonnet 5"), "Claude major version");
		check(chat.getAvailableModels().contains("openrouter:openrouter/auto"), "OpenRouter is selectable");
		String custom = "openrouter:vendor/model:free";
		String parent = chat.getSelectedModel();
		try {
			chat.setSelectedModel(custom);
			check(custom.equals(chat.getSelectedModel()), "OpenRouter keeps model variants");
			check("auto".equals(chat.getReasoningEffort()), "OpenRouter starts with model defaults");
			var restored = new AIChatDisplay(createPanel(), "", WIDTH, HEIGHT, com.jinteractive.main.Fonts.FONT);
			check(custom.equals(restored.getSelectedModel()), "custom OpenRouter model survives reopening the panel");
		} finally {
			chat.setSelectedModel(parent);
		}
		String local = "ollama:gpt-6.3-astra:latest";
		check(AIChatDisplay.modelDisplayName(local).equals(local), "local models keep their tags");
		check(chat.getAvailableModels().contains("openai:gpt-6.3-astra"), "model selection retains provider IDs");
	}

	private static void checkSubagentLogs(AIChatDisplay chat) throws Exception {
		var original = chat.getConversation();
		var conversation = chat.newConversation();
		chat.setConversation(conversation);
		conversation.setRunning(true);
		var parent = new McpAgentChatListener(conversation, null);
		parent.onText("I'll check the graph and its outputs in parallel.");
		parent.onToolCall("spawn_subagent", "{}");
		var access = Map.of("neu", List.of("get_node", "get_graph"), "comfyui", List.of("comfyui_nodes"));
		var first = parent.onSubagent(1, "ollama:helper", "Inspect the graph inputs and report any missing connections.", access, () -> {});
		parent.onToolResult("spawn_subagent", false, "Started");
		var stopped = new java.util.concurrent.CountDownLatch(1);
		var second = parent.onSubagent(2, "openai:gpt-6.3-astra", "Review the latest outputs.", Map.of(), stopped::countDown);
		parent.onToolCall("wait_subagent", "{\"id\":1}");
		parent.onToolResult("wait_subagent", false, "Still running");
		first.onThinking("Check connections.");
		first.onText("I'll inspect the input nodes.");
		second.onToolCall("list_tool_outputs", "{}");
		first.onToolStart("a", "get_node", new JSONObject().put("id", 1));
		first.onToolStart("b", "get_node", new JSONObject().put("query", "x".repeat(3000) + " end"));
		String largeOutput = "z".repeat(5000) + " result";
		first.onToolEnd("b", "get_node", false, largeOutput, List.of());
		first.onToolEnd("a", "get_node", false, "{\"id\":1,\"connected\":true}", List.of());
		first.onText("All inputs are connected.");
		var card = conversation.messages.get(1);
		var log = card.subagent;
		var other = conversation.messages.get(2);
		check(conversation.messages.size() == 3 && log != null && other.subagent != null, "one card per worker without polls");
		check(card.getState() == MessageState.STREAMING && log.transcript.messages.size() == 6, "live nested messages");
		check(log.transcript.messages.get(1).isThinking(), "child reasoning uses the thinking row");
		check(log.transcript.messages.get(3).toolResult.text().contains("connected"), "parallel calls paired by id");
		check(log.transcript.messages.get(4).toolInput.contains(" end"), "unabridged child input");
		check(other.subagent.transcript.messages.size() == 2, "siblings isolated");
		BufferedImage folded = render(chat, null);
		List<?> boxes = (List<?>) get(chat, "frameBoxes");
		check(boxes.size() == 3, "children start folded");
		Rectangle header = boxBounds(boxes.get(1));
		checkBlackPadding(folded, header, "subagent header");
		clickHit(chat, "subagent-access");
		render(chat, null);
		check(log.showingAccess && log.toolCount == 3, "card shows the granted count independent of call count");
		String shown = log.visibleMessages().getFirst().getContent();
		check(shown.contains("get_graph") && shown.contains("comfyui_nodes") && !shown.contains("comfyui_run"),
				"access includes unused grants and excludes denied tools");
		clickHit(chat, "subagent-access");
		BufferedImage expanded = render(chat, null);
		boxes = (List<?>) get(chat, "frameBoxes");
		check(boxes.size() == 7 && boxBounds(boxes.get(2)).x > header.x, "indented child rows with folded tool group");
		checkBlackPadding(expanded, boxBounds(boxes.get(2)), "nested task message");
		clickHit(chat, "group");
		render(chat, null);
		boxes = (List<?>) get(chat, "frameBoxes");
		Rectangle tool = boxBounds(boxes.get(5));
		clickAt(chat, tool.x + 12, tool.y + 5);
		first.onEnd("All inputs are connected.", null);
		long duration = log.elapsedMillis();
		render(chat, null);
		check(boxBounds(((List<?>) get(chat, "frameBoxes")).get(5)).height > tool.height, "child tool inspector expands");
		check(card.getState() == MessageState.COMPLETE && log.transcript.messages.size() == 6, "final stream not duplicated");
		clickAt(chat, header.x + 12, header.y + 15);
		render(chat, null);
		check(((List<?>) get(chat, "frameBoxes")).size() == 3, "collapse hides child rows");
		var saved = conversation.snapshot().json();
		clickHit(chat, "stop-subagent");
		check(stopped.await(2, java.util.concurrent.TimeUnit.SECONDS), "stop reaches the selected child");
		second.onEnd(null, new com.neoloom.mcp.McpAgent.StoppedException());
		second.onText("late output");
		check(other.getState() == MessageState.CANCELLED && conversation.isRunning(), "parent stays live after child stop");
		check(other.subagent.transcript.messages.getLast().getState() == MessageState.CANCELLED, "pending tool stopped");
		var third = parent.onSubagent(3, "local:helper", "Inspect video.", Map.of(), () -> {});
		third.onEnd(null, new IllegalStateException("Model unavailable"));
		check(conversation.messages.getLast().getState() == MessageState.ERROR
				&& conversation.messages.getLast().subagent.transcript.messages.getLast().getContent().contains("unavailable"),
				"failure is visible without polling");
		parent.onToolCall("spawn_subagent", "{}");
		parent.onToolResult("spawn_subagent", true, "Missing task");
		check(conversation.messages.getLast().getState() == MessageState.ERROR, "failed delegation remains visible");
		check(log.elapsedMillis() == duration, "elapsed time freezes");
		check(conversation.exportMessages().length() == 1, "child logs stay out of the parent context");
		var restored = chat.newConversation();
		restored.restore(new JSONObject(saved.toString()), new com.neoloom.mcp.AgentSession());
		var history = restored.messages.get(1).subagent;
		check(history.access.equals(access) && restored.messages.get(2).subagent.access.isEmpty(),
				"saved grants include tool-free children");
		check(history.elapsedMillis() == duration && history.header.getState() == MessageState.COMPLETE, "duration restored");
		check(history.transcript.messages.get(3).toolResult.text().equals(largeOutput)
				&& history.transcript.messages.get(3).toolInput.contains(" end"), "full tool history restored");
		check(restored.messages.get(2).getState() == MessageState.CANCELLED
				&& restored.messages.get(2).subagent.transcript.messages.getLast().getState() == MessageState.CANCELLED,
				"interrupted child and tool cannot resume spinning");
		check(restored.exportMessages().length() == 1, "restored child logs stay local");
		conversation.setRunning(false);
		chat.setConversation(original);
	}

	private static void checkLogScrolling(GraphicsPanel panel, AIChatDisplay chat, ChatViewport view) throws Exception {
		var original = chat.getConversation();
		var conversation = chat.newConversation();
		chat.setConversation(conversation);
		Display.setHovered(chat);
		try {
			var parent = new McpAgentChatListener(conversation, null);
			var tools = java.util.stream.IntStream.range(0, 70).mapToObj(i -> "inspect_node_" + i).toList();
			var child = parent.onSubagent(1, "ollama:helper", "Inspect the graph connections.", Map.of("neu", tools), () -> {});
			var log = conversation.messages.getFirst().subagent;
			ChatViewport inner = log.viewport;
			render(chat, null);
			clickHit(chat, "subagent");
			render(chat, null);
			int shortHeight = inner.area.height;
			check(shortHeight > 0 && inner.scrollThumb.isEmpty(), "short log fits without a scrollbar");

			for (int i = 1; i <= 24; i++) {
				child.onText("Checking the connections of node " + i + ".");
				child.onToolCall("get_node", "{\"id\":" + i + "}");
				child.onToolResult("get_node", false, "{\"connected\":true}");
			}
			for (int i = 0; i < 24; i++) conversation.addMessage(MessageRole.ASSISTANT, "Parent message " + i);
			view.scrollToTop();
			render(chat, null);
			check(inner.area.height == Math.min(360, view.area.height / 2) && inner.area.height > shortHeight,
					"long logs are capped within the panel");
			check(inner.maxScrollOffset > 0 && inner.scrollPos == inner.maxScrollOffset
					&& !inner.scrollThumb.isEmpty(), "scrollable log follows streaming output");
			int parentMax = view.maxScrollOffset;
			Rectangle header = boxBounds(((List<?>) get(chat, "frameBoxes")).getFirst());
			var mouse = new Vector2D(chat.bounds.getX() + inner.area.getCenterX(),
					chat.bounds.getY() + inner.area.getCenterY());
			chat.onScroll(mouse, 2);
			check(inner.scrollTarget < inner.maxScrollOffset && view.scrollTarget == 0, "wheel targets the child");
			float reading = inner.scrollTarget;
			child.onText("Connections checked.");
			render(chat, null);
			check(inner.scrollTarget == reading && view.maxScrollOffset == parentMax, "new output preserves reading position");
			check(header.equals(boxBounds(((List<?>) get(chat, "frameBoxes")).getFirst())), "log header stays fixed");
			clickHit(chat, "subagent-access");
			render(chat, null);
			check(log.accessView.maxScrollOffset > 0 && log.accessView.scrollPos == 0, "long access list starts at the top");
			chat.onScroll(mouse, -2);
			check(log.accessView.scrollTarget > 0 && inner.scrollTarget == reading, "access list scrolls independently");
			clickHit(chat, "subagent-access");
			render(chat, null);
			check(inner.scrollTarget == reading, "return to the same point in the log");
			clickPicker(chat, inner.scrollThumb);
			check(inner.draggingScrollbar && !view.draggingScrollbar, "drag selects only the child scrollbar");
			var screen = panel.getCamera(1).worldToScreen(mouse);
			panel.getInputController().setManualMousePosition(screen.x, screen.y);
			render(chat, null);
			check(inner.scrollPos < reading && view.scrollPos == 0, "dragging moves only the child transcript");
			chat.onMouseUp(mouse, ButtonType.LEFT);
			check(!inner.draggingScrollbar, "releasing the thumb ends the drag");

			inner.scrollToTop();
			render(chat, null);
			ChatMarkdown.Hit tool = null;
			for (Object item : (List<?>) get(chat, "frameHits")) {
				var hit = (ChatMarkdown.Hit) item;
				if (hit.kind.equals("tool") && inner.area.contains(hit.bounds)) tool = hit;
			}
			check(tool != null, "visible child tools are clickable");
			int oldMax = inner.maxScrollOffset;
			clickAt(chat, tool.bounds.x + 5, tool.bounds.y + 5);
			render(chat, null);
			check(inner.maxScrollOffset > oldMax && inner.scrollTarget > 0 && view.scrollTarget == 0,
					"tool expansion scrolls inside the log");
			for (Object item : (List<?>) get(chat, "frameHits")) {
				var hit = (ChatMarkdown.Hit) item;
				if (log.transcript.messages.contains(hit.owner) && !hit.bounds.isEmpty())
					check(inner.area.contains(hit.bounds), "child actions are clipped at the log boundary");
			}
			chat.resize(WIDTH, 500);
			render(chat, null);
			check(inner.area.height == view.area.height / 2, "log shrinks with a short panel");
			clickAt(chat, header.x + 12, header.y + 15);
			render(chat, null);
			chat.onScroll(mouse, -2);
			check(view.scrollTarget > 0, "a folded log no longer intercepts scrolling");
		} finally {
			Display.setHovered(null);
			chat.resize(WIDTH, HEIGHT);
			chat.setConversation(original);
		}
	}

	private static void clickHit(AIChatDisplay chat, String kind) throws Exception {
		for (Object item : (List<?>) get(chat, "frameHits")) {
			ChatMarkdown.Hit hit = (ChatMarkdown.Hit) item;
			if (kind.equals(hit.kind)) {
				clickAt(chat, (int) hit.bounds.getCenterX(), (int) hit.bounds.getCenterY());
				return;
			}
		}
		throw new AssertionError("Missing " + kind);
	}

	private static void checkSubagentPicker(AIChatDisplay chat) throws Exception {
		var preferences = java.util.prefs.Preferences.userRoot().node("com/neoloom/aichat");
		String previous = preferences.get("subagentModel", "");
		String parent = chat.getSelectedModel();
		try {
			chat.resize(440, 400);
			render(chat, null);
			var button = (Rectangle) get(chat, "subagentButton");
			check(!button.intersects((Rectangle) get(chat, "newChatButton")), "subagent picker fits narrow panel");
			Display.setHovered(chat);
			clickPicker(chat, button);
			render(chat, null);
			var menu = (Rectangle) get(chat, "modelDropdownRect");
			check(menu.x >= 0 && menu.getMaxX() <= 440, "subagent dropdown fits narrow panel");
			List<?> rows = (List<?>) get(chat, "modelDropdownItems");
			check(rows.size() == chat.getAvailableModels().size() + 3, "parent catalog plus inheritance, Off and custom OpenRouter ID");
			int index = parent.equals(chat.getAvailableModels().getFirst()) ? 1 : 0;
			String child = chat.getAvailableModels().get(index);
			clickPicker(chat, new Rectangle(menu.x, menu.y + 4 + 28 * (index + 3), menu.width, 28));
			check(chat.getSubagentModel().equals(child), "select independent subagent model");
			check(chat.getSelectedModel().equals(parent), "parent unchanged");
			check(child.equals(preferences.get("subagentModel", "")), "subagent model saved independently");
			render(chat, null);
			clickPicker(chat, button);
			render(chat, null);
			menu = (Rectangle) get(chat, "modelDropdownRect");
			clickPicker(chat, new Rectangle(menu.x, menu.y + 4 + 28, menu.width, 28));
			check(chat.getSubagentModel() == null && parent.equals(chat.getSelectedModel()), "Off only disables children");
			check("off".equals(preferences.get("subagentModel", "")), "Off saved");
			var restored = new AIChatDisplay(createPanel(), "", WIDTH, HEIGHT, com.jinteractive.main.Fonts.FONT);
			check(restored.getSubagentModel() == null, "Off survives reopening the panel");
			render(chat, null);
			Display.setHovered(chat);
			clickPicker(chat, button);
			render(chat, null);
			menu = (Rectangle) get(chat, "modelDropdownRect");
			clickPicker(chat, new Rectangle(menu.x, menu.y + 4, menu.width, 28));
			check(chat.getSubagentModel().equals(parent), "inherit the parent model");
		} finally {
			if (previous.isEmpty()) preferences.remove("subagentModel");
			else preferences.put("subagentModel", previous);
			preferences.flush();
			Display.setHovered(null);
			chat.resize(WIDTH, HEIGHT);
		}
	}

	private static void clickPicker(AIChatDisplay chat, Rectangle bounds) {
		chat.onMouseDown(new Vector2D(chat.bounds.getX() + bounds.getCenterX(), chat.bounds.getY() + bounds.getCenterY()),
				ButtonType.LEFT);
	}

	/** A new chat can be undone, restoring the old log, until a message is sent. */
	private static void checkUndoNewChat(GraphicsPanel panel, AIChatDisplay chat) {
		chat.clearChat();
		check(!chat.canUndoNewChat(), "clearing an empty chat leaves nothing to undo");
		fill(chat, 4);
		int before = chat.getMessages().size();
		String firstId = chat.getMessages().get(0).getId();
		chat.clearChat();
		check(chat.getMessages().isEmpty(), "a new chat starts empty");
		check(chat.canUndoNewChat(), "a fresh new chat can be undone");
		chat.undoNewChat();
		check(chat.getMessages().size() == before, "undo restores every message");
		check(chat.getMessages().get(0).getId().equals(firstId), "undo restores the same messages");
		check(!chat.canUndoNewChat(), "undo is spent once used");

		chat.clearChat();
		type(panel, chat, "hello");
		press(panel, chat, KeyEvent.VK_ENTER, 0);
		check(!chat.canUndoNewChat(), "sending a message ends the undo window");
		chat.clearChat();
		chat.clearChat();
	}

	private static void checkWebp(AIChatDisplay chat, Path folder) throws Exception {
		// A translucent red 1200 × 600 lossless WebP.
		String data = "UklGRj4AAABXRUJQVlA4TDIAAAAvr8SVEAcQ/Y/+BQAU6f9/iuh/6n//+9///ve///3vf//73//+97///e9///vf//4fHQ==";
		File file = Files.write(folder.resolve("picture.webp"), Base64.getDecoder().decode(data)).toFile();
		check(chat.attachImageFile(file), "WebP attachment accepted");
		render(chat, null);
		Map<?, ?> thumbnails = (Map<?, ?>) get(chat, "thumbnails");
		ToolMedia tool = ToolMedia.from("data:image/webp;base64," + data, folder);
		tool.requestThumbnail();
		long deadline = System.nanoTime() + 5_000_000_000L;
		while ((!thumbnails.containsKey(file) || tool.thumbnail == null) && System.nanoTime() < deadline) Thread.sleep(10);
		BufferedImage thumb = (BufferedImage) thumbnails.get(file);
		check(thumb != null && thumb.getWidth() == 360 && thumb.getHeight() == 180, "WebP composer thumbnail");
		check(tool.thumbnail != null && tool.thumbnail.getWidth() == 240 && tool.thumbnail.getRGB(0, 0) == 0x7fff0000,
				"WebP tool thumbnail with alpha");
		check(((BufferedImage) tool.loadOriginal()).getWidth() == 1200, "WebP original opens at full resolution");
		chat.getConversation().draftImages.remove(file);
	}

	/** Attached snips: composer thumbnails, image-only sends, bubbles, history, and the crop math. */
	private static void checkSnips(GraphicsPanel panel, AIChatDisplay chat) throws Exception {
		chat.clearChat();
		chat.clearInput();
		render(chat, null);
		int bare = ((Rectangle) get(chat, "composerRect")).height;
		BufferedImage snip = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = snip.createGraphics();
		g.setColor(new java.awt.Color(0xE8436D));
		g.fillRect(20, 20, 280, 140);
		g.dispose();
		chat.attachImage(snip);
		for (int i = 0; i < 200 && chat.getAttachments().isEmpty(); i++) {
			Thread.sleep(10); // saved in the background
		}
		check(chat.getAttachments().size() == 1, "the snip is attached");
		File saved = chat.getAttachments().get(0);
		check(saved.isFile() && saved.getName().endsWith(".png"), "the snip is saved as a PNG: " + saved);
		render(chat, null);
		int withSnip = ((Rectangle) get(chat, "composerRect")).height;
		check(withSnip > bare, "composer grows to show the snip (" + bare + " -> " + withSnip + ")");

		// Each tab keeps its own draft snips.
		AIChatDisplay.Conversation first = chat.getConversation();
		chat.setConversation(chat.newConversation());
		check(chat.getAttachments().isEmpty(), "another tab's draft has no snips");
		chat.setConversation(first);
		check(chat.getAttachments().size() == 1, "switching back restores the draft's snips");

		// A snip alone can be sent; the callback gets the files.
		List<Object> sent = new java.util.ArrayList<>();
		chat.setCallback(new com.neoloom.gui.callbacks.AIChatCallback() {
			@Override
			public void onMessageSent(String message) {
				throw new AssertionError("the two-argument callback should be used");
			}

			@Override
			public void onMessageSent(String message, List<File> images) {
				sent.add(message);
				sent.add(images);
				chat.getConversation().addMessage(MessageRole.USER, message, images);
			}

			@Override
			public void onTyping(String text) {
			}

			@Override
			public void onChatCleared() {
			}

			@Override
			public void onMessageInteraction(AIChatDisplay.ChatMessage message) {
			}

			@Override
			public void onLinkClicked(String url) {
			}

			@Override
			public void onModelChanged(String selectedModel) {
			}

			@Override
			public void onMessageStopped() {
			}
		});
		press(panel, chat, KeyEvent.VK_ENTER, 0);
		check(sent.size() == 2 && "".equals(sent.get(0)) && List.of(saved).equals(sent.get(1)),
				"Enter sends the snip without text: " + sent);
		check(chat.getAttachments().isEmpty(), "sending clears the draft's snips");

		render(chat, null);
		List<?> boxes = (List<?>) get(chat, "frameBoxes");
		Rectangle bubble = boxBounds(boxes.get(boxes.size() - 1));
		check(bubble.height >= 96, "the bubble is tall enough for its thumbnail (" + bubble.height + ")");
		boolean imageHit = false;
		for (Object hit : (List<?>) get(chat, "frameHits")) {
			imageHit |= "image".equals(((ChatMarkdown.Hit) hit).kind);
		}
		check(imageHit, "sent snips are clickable");
		chat.getConversation().addMessage(MessageRole.USER, "Why is this node red?", List.of(saved));
		chat.getConversation().addMessage(MessageRole.ASSISTANT, "The **Resize** node has no input connected.");
		render(chat, null);

		// History carries the snips' paths, and they survive an export round trip.
		String exported = chat.exportMessages().toString();
		check(exported.contains(saved.getAbsolutePath().replace("/", "\\/"))
				|| exported.contains(saved.getAbsolutePath()), "history lists snip paths: " + exported);
		chat.importMessages(chat.exportMessages());
		check(chat.getMessages().get(1).getImages().equals(List.of(saved)), "import restores snips");
		chat.setCallback(null);

		// Cropping maps window points to display pixels.
		BufferedImage frame = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
		BufferedImage crop = WindowSnipper.crop(frame, new Rectangle(10, 10, 20, 10), 2);
		check(crop.getWidth() == 40 && crop.getHeight() == 20, "crop is at display resolution");
		BufferedImage edge = WindowSnipper.crop(frame, new Rectangle(90, 40, 50, 50), 2);
		check(edge.getWidth() == 20 && edge.getHeight() == 20, "crop is clamped to the window");
		check(WindowSnipper.crop(frame, new Rectangle(500, 500, 5, 5), 2) == null, "crop outside the window is null");
		chat.clearChat();
	}

	private static void checkMentions() {
		NeuFileMentions mentions = NeuFileMentions.shared();
		mentions.scanNow();
		List<NeuFileMentions.Mention> found = mentions
				.findMentions("see @util/join-words, then @\"3d tests\" but not me@example.com or @missing");
		check(found.size() == 2, "two mentions resolve, got " + found.size());
		check(found.get(0).entry().path().equals("util/join-words"), "trailing punctuation is not part of a mention");
		check(found.get(1).entry().name().equals("3d tests"), "quoted mention");
		check(NeuFileMentions.token("3d tests").equals("@\"3d tests\""), "paths with spaces are quoted");
		check(NeuFileMentions.token("util/join-words").equals("@util/join-words"), "plain paths are not quoted");
		check(mentions.search("jw", 5).get(0).path().equals("util/join-words"), "letters in order match");
		check(mentions.search("image", 5).get(0).path().equals("image-edit"), "name prefix ranks first");
		check(mentions.expand("nothing here").equals("nothing here"), "messages without mentions are unchanged");
	}

	private static void fill(AIChatDisplay chat, int count) {
		AIChatDisplay.Conversation conversation = chat.getConversation();
		for (int i = 0; i < count; i++) {
			switch (i % 4) {
			case 0:
				conversation.addMessage(MessageRole.USER, "Build me a graph that loads @image-edit and step " + i);
				break;
			case 1:
				conversation.addMessage(MessageRole.ASSISTANT, "## Plan " + i + "\n\nI will:\n- add a **Text** node\n"
						+ "- connect it to `Resize`\n\n```python\nprint('hello')\nfor x in range(3):\n    print(x)\n```\n"
						+ "Docs: https://example.com/docs");
				break;
			case 2: {
				String id = conversation.addStreamingMessage(MessageRole.SYSTEM,
						"Tool: mcp__neu__get_graph\n{}\n→ 3 nodes, 2 connections");
				conversation.setMessageState(id, MessageState.COMPLETE);
				break;
			}
			default:
				conversation.addMessage(MessageRole.ASSISTANT, "Done with step " + i + ". ".repeat(1 + i % 7)
						+ "This reply is long enough to wrap onto a second line inside the panel width.");
				break;
			}
		}
	}

	private static int gapBelowLastMessage(AIChatDisplay chat) throws Exception {
		Rectangle area = ((ChatViewport) get(chat, "view")).area;
		List<?> boxes = (List<?>) get(chat, "frameBoxes");
		Rectangle last = boxBounds(boxes.get(boxes.size() - 1));
		return area.y + area.height - (last.y + last.height);
	}

	private static Rectangle boxBounds(Object box) throws Exception {
		var method = box.getClass().getDeclaredMethod("bounds");
		method.setAccessible(true);
		return (Rectangle) method.invoke(box);
	}

	private static void checkBlackPadding(BufferedImage image, Rectangle row, String label) {
		// In the top padding, inside these right-aligned messages and clear of the Stop button.
		check(image.getRGB(row.x + row.width - 72, row.y + 4) == java.awt.Color.BLACK.getRGB(),
				label + " has a pure black background");
	}

	private static BufferedImage render(AIChatDisplay chat, String file) throws Exception {
		BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		chat.think(0.016f);
		chat.draw(g);
		g.dispose();
		if (file != null) {
			ImageIO.write(image, "png", new File(file));
		}
		return image;
	}

	private static void type(GraphicsPanel panel, AIChatDisplay chat, String text) {
		for (char c : text.toCharArray()) {
			chat.keyTyped(new KeyEvent(panel, KeyEvent.KEY_TYPED, 0, 0, KeyEvent.VK_UNDEFINED, c));
		}
	}

	private static void press(GraphicsPanel panel, AIChatDisplay chat, int code, int modifiers) {
		chat.keyPressed(new KeyEvent(panel, KeyEvent.KEY_PRESSED, 0, modifiers, code, KeyEvent.CHAR_UNDEFINED));
	}

	private static void clickAt(AIChatDisplay chat, int x, int y) throws Exception {
		// Route through the hit list directly: headless panels have no real mouse.
		List<?> hits = (List<?>) get(chat, "frameHits");
		for (Object hit : hits) {
			ChatMarkdown.Hit h = (ChatMarkdown.Hit) hit;
			if (h.bounds.contains(x, y)) {
				var method = AIChatDisplay.class.getDeclaredMethod("handleHit", ChatMarkdown.Hit.class);
				method.setAccessible(true);
				method.invoke(chat, h);
				return;
			}
		}
		throw new AssertionError("nothing clickable at " + x + "," + y);
	}

	private static Object get(Object target, String name) throws Exception {
		Field field = AIChatDisplay.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(target);
	}

	private static GraphicsPanel createPanel() {
		GraphicsPanel panel = new GraphicsPanel(60) {
			private static final long serialVersionUID = 1L;

			@Override
			public void init() {
			}

			@Override
			public void drawGui(Graphics2D graphics) {
			}

			@Override
			public void draw(Graphics2D graphics) {
			}

			@Override
			public void update(float delta) {
			}

			@Override
			public void onMouseDrag(ButtonType button) {
			}
		};
		while (panel.cameras.size() < 4) {
			panel.cameras.add(new Camera(panel, 1f, 1f));
		}
		panel.setSize(WIDTH, HEIGHT);
		return panel;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
