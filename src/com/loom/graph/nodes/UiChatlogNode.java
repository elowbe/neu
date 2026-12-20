package com.loom.graph.nodes;

import java.awt.Font;
import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.callbacks.ChatlogCallback;
import com.jinteractive.gui.neo.ChatlogDisplay;
import com.jinteractive.gui.neo.chat.ChatSubmission;
import com.loom.gui.LoomUiTheme;

/**
 * @deprecated Use {@link UiAgentChatNode}, which talks to the AI itself and calls graph
 *             tools through AgentToolResponse nodes instead of relying on outside chat nodes.
 */
@Deprecated
public class UiChatlogNode extends BaseUINode {
    {
        nodeDescription = "Deprecated: use UiAgentChatNode. Creates a modern multi-session chat UI: tabs for separate conversations, Markdown rendering with code highlighting, tables and links, inline images/GIFs/video/audio, collapsible reasoning and tool output, message copy/edit/regenerate, and a composer with image/file attachments (picker, paste, drag-and-drop). The display keeps each session's chatlog (optionally saved to historyFile). On submit it publishes the text (attached files appear in it as numbered references such as <image1>, <video1>, <file1>), the history before the message (currentChatlog), the attachments (each with its matching \"ref\") and image paths, then pulses onMessageSubmit; while that runs, chatlogs set into the UI update the session the message came from, and in-place streaming edits are shown live. previousChatlog is always the chatlog without its most recent message and only changes when messages are added, removed or edited (not while a reply streams). Also publishes selection, deletion, clearing, session-change and stop events.";
    }


	public UiChatlogNode(Graph graph) {
		super(graph, true);

		// Configuration attributes
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "min-width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "max-width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "appendSubmittedMessage", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "fadeIn", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "placeholder", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "historyFile", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "showTabs", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "allowAttachments", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "renderMarkdown", IOState.INPUT, false));

		// Callback output attributes
		addAttribute(new Attribute(this, Boolean.class, "onNewMessage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onMessageDelete", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onChatClear", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onMessageSelect", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onChatlogChange", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onMessageSubmit", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onSessionChange", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onStopRequested", IOState.OUTPUT, false));

		// Data attributes for passing information to connected nodes
		addAttribute(new Attribute(this, JSONObject.class, "lastNewMessage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "lastDeletedMessage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "lastDeletedIndex", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "lastSubmittedText", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "lastSubmittedMessage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "lastSubmittedAttachments", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "lastSubmittedImages", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "selectedMessageIndices", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "currentChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "previousChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "activeSessionId", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "sessions", IOState.OUTPUT, false));

		// Set default values
		setAttributeValue("max-width", 800);
		setAttributeValue("min-width", 400);
		setAttributeValue("height", 640);
		setAttributeValue("appendSubmittedMessage", true);
		setAttributeValue("fadeIn", true);
		setAttributeValue("showTabs", true);
		setAttributeValue("allowAttachments", true);
		setAttributeValue("renderMarkdown", true);
	}

	private boolean booleanInput(String name, boolean fallback) {
		Object value = getAttribute(name).getValue();
		if (value instanceof Boolean) {
			return (Boolean) value;
		}
		if (value != null && !value.toString().isBlank()) {
			return Boolean.parseBoolean(value.toString().trim());
		}
		return fallback;
	}

	@Override
	public void execute() {
		Font font = getAttributeValueAs("font", Font.class);
		int maxWidth = getAttributeValueAs("max-width", Integer.class);
		int minWidth = getAttributeValueAs("min-width", Integer.class);
		int height = getAttributeValueAs("height", Integer.class);
		String label = getAttributeValueAs("label", String.class);
		String placeholder = getAttributeValueAs("placeholder", String.class);
		String historyFile = getAttributeValueAs("historyFile", String.class);

		// Get descendant nodes for each callback
		ArrayList<Node> newMessageDescendants = getGraph().getAllDescendants(getAttribute("onNewMessage"));
		ArrayList<Node> deleteDescendants = getGraph().getAllDescendants(getAttribute("onMessageDelete"));
		ArrayList<Node> clearDescendants = getGraph().getAllDescendants(getAttribute("onChatClear"));
		ArrayList<Node> selectDescendants = getGraph().getAllDescendants(getAttribute("onMessageSelect"));
		ArrayList<Node> changeDescendants = getGraph().getAllDescendants(getAttribute("onChatlogChange"));
		ArrayList<Node> submitDescendants = getGraph().getAllDescendants(getAttribute("onMessageSubmit"));
		ArrayList<Node> sessionDescendants = getGraph().getAllDescendants(getAttribute("onSessionChange"));
		ArrayList<Node> stopDescendants = getGraph().getAllDescendants(getAttribute("onStopRequested"));

		ChatlogDisplay chatDisplay = new ChatlogDisplay(getCamera().graphicsPanel, label, minWidth, maxWidth, font);
		chatDisplay.setTheme(LoomUiTheme.chatTheme());
		chatDisplay.setFixedSize(maxWidth, height);
		chatDisplay.setAppendSubmittedMessage(booleanInput("appendSubmittedMessage", true));
		chatDisplay.setFadeInEnabled(booleanInput("fadeIn", true));
		chatDisplay.setShowTabs(booleanInput("showTabs", true));
		chatDisplay.setAttachmentsEnabled(booleanInput("allowAttachments", true));
		chatDisplay.setMarkdownEnabled(booleanInput("renderMarkdown", true));
		chatDisplay.setPlaceholder(placeholder);
		if (historyFile != null && !historyFile.isBlank()) {
			String path = historyFile.trim();
			if (path.startsWith("~/")) {
				path = System.getProperty("user.home") + path.substring(1);
			}
			chatDisplay.setPersistenceFile(new File(path));
		}
		chatDisplay.visible = true;
		chatDisplay.hidden = false;
		Node thisNode = this;
		setAttributeValue("activeSessionId", chatDisplay.getActiveSessionId());
		setAttributeValue("sessions", chatDisplay.getSessionsSummary());
		publishChatlog(chatDisplay.getChatlog());

		// Set up the callback
		chatDisplay.callback = new ChatlogCallback() {
			@Override
			public void onNewMessage(JSONObject message, JSONArray updatedChatlog) {
				new Thread(() -> {
					try {
						// Set data attributes
						setAttributeValue("lastNewMessage", message);
						publishChatlog(updatedChatlog);

						// Trigger descendants
						triggerDescendants(newMessageDescendants, "onNewMessage", thisNode);
					} finally {
						setAttributeValue("onNewMessage", null);
					}
				}).start();
			}

			@Override
			public void onMessageDelete(int deletedIndex, JSONObject deletedMessage, JSONArray updatedChatlog) {
				new Thread(() -> {
					try {
						// Set data attributes
						setAttributeValue("lastDeletedIndex", deletedIndex);
						setAttributeValue("lastDeletedMessage", deletedMessage);
						publishChatlog(updatedChatlog);

						// Trigger descendants
						triggerDescendants(deleteDescendants, "onMessageDelete", thisNode);
					} finally {
						setAttributeValue("onMessageDelete", null);
					}
				}).start();
			}

			@Override
			public void onChatClear() {
				new Thread(() -> {
					try {
						// Set data attributes
						publishChatlog(new JSONArray());

						// Trigger descendants
						triggerDescendants(clearDescendants, "onChatClear", thisNode);
					} finally {
						setAttributeValue("onChatClear", null);
					}
				}).start();
			}

			@Override
			public void onMessageSelect(int[] selectedIndices) {
				new Thread(() -> {
					try {
						// Convert to JSONArray for attribute
						JSONArray indicesArray = new JSONArray();
						for (int index : selectedIndices) {
							indicesArray.put(index);
						}
						setAttributeValue("selectedMessageIndices", indicesArray);

						// Trigger descendants
						triggerDescendants(selectDescendants, "onMessageSelect", thisNode);
					} finally {
						setAttributeValue("onMessageSelect", null);
					}
				}).start();
			}

			@Override
			public void onChatlogChange(JSONArray oldChatlog, JSONArray newChatlog) {
				setAttributeValue("sessions", chatDisplay.getSessionsSummary());
				if (changeDescendants.isEmpty()) {
					publishChatlog(newChatlog);
					return;
				}
				new Thread(() -> {
					try {
						// Set data attributes
						publishChatlog(newChatlog);

						// Trigger descendants
						triggerDescendants(changeDescendants, "onChatlogChange", thisNode);
					} finally {
						setAttributeValue("onChatlogChange", null);
					}
				}).start();
			}

			@Override
			public void onSessionChange(String sessionId, JSONArray chatlog) {
				new Thread(() -> {
					try {
						setAttributeValue("activeSessionId", sessionId);
						publishChatlog(chatlog);
						setAttributeValue("sessions", chatDisplay.getSessionsSummary());
						triggerDescendants(sessionDescendants, "onSessionChange", thisNode);
					} finally {
						setAttributeValue("onSessionChange", null);
					}
				}).start();
			}

			@Override
			public void onStopRequested(String sessionId) {
				new Thread(() -> {
					try {
						triggerDescendants(stopDescendants, "onStopRequested", thisNode);
					} finally {
						setAttributeValue("onStopRequested", null);
					}
				}).start();
			}
		};

		// Submissions run one at a time so a second message (from any tab) waits for the
		// graph to finish answering the first.
		ExecutorService submissions = Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "UiChatlogSubmit");
			thread.setDaemon(true);
			return thread;
		});
		chatDisplay.setSubmissionListener(submission -> submissions.submit(() -> handleSubmission(chatDisplay,
				submission, submitDescendants, thisNode)));

		setUIOutput(chatDisplay);
		getGraph().createdDisplays.add(chatDisplay);
		super.execute();
		// Keep the node alive while the display exists
		while (getGraph().isRunning && !chatDisplay.isDestroyed()) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
		}
		submissions.shutdownNow();
	}

	private JSONArray lastPreviousChatlog;

	/**
	 * Publishes {@code chatlog} as currentChatlog and everything before its most recent
	 * message as previousChatlog. previousChatlog only changes when a message is added,
	 * removed or edited earlier in the log, never while the latest message streams in.
	 */
	private void publishChatlog(JSONArray chatlog) {
		JSONArray log = chatlog != null ? chatlog : new JSONArray();
		setAttributeValue("currentChatlog", log);
		JSONArray previous = new JSONArray();
		for (int i = 0; i < log.length() - 1; i++) {
			previous.put(log.opt(i));
		}
		publishPrevious(previous);
	}

	private synchronized void publishPrevious(JSONArray previous) {
		JSONArray last = lastPreviousChatlog;
		if (last != null && last.length() == previous.length() && last.similar(previous)) {
			return;
		}
		JSONArray copy = new JSONArray();
		for (int i = 0; i < previous.length(); i++) {
			copy.put(previous.opt(i));
		}
		lastPreviousChatlog = copy;
		setAttributeValue("previousChatlog", copy);
	}

	private void handleSubmission(ChatlogDisplay chatDisplay, ChatSubmission submission, ArrayList<Node> submitDescendants,
			Node thisNode) {
		chatDisplay.beginSubmission(submission);
		try {
			JSONArray images = submission.imageSources();
			setAttributeValue("lastSubmittedText", submission.text);
			setAttributeValue("lastSubmittedMessage", submission.userMessage);
			setAttributeValue("lastSubmittedAttachments", submission.attachmentsJson());
			// Left empty when there are no images so chat nodes' image(s) input stays unset.
			setAttributeValue("lastSubmittedImages", images.isEmpty() ? null : images);
			// The submitted message is the most recent one, so the history before it is "previous".
			setAttributeValue("currentChatlog", submission.history);
			publishPrevious(submission.history);
			setAttributeValue("activeSessionId", submission.sessionId);

			triggerDescendants(submitDescendants, "onMessageSubmit", thisNode);
		} catch (Exception e) {
			System.err.println("UiChatlogNode: error handling submission: " + e.getMessage());
		} finally {
			setAttributeValue("onMessageSubmit", null);
			chatDisplay.completeSubmission(submission);
			setAttributeValue("sessions", chatDisplay.getSessionsSummary());
		}
	}

}
