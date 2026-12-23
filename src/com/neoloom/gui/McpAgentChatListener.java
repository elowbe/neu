package com.neoloom.gui;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;

import com.neoloom.gui.AIChatDisplay.ChatMessage;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageRole;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageState;
import com.neoloom.mcp.AgentTodos;
import com.neoloom.mcp.McpAgent;
import com.neoloom.mcp.NeuMcpAgentService;

/**
 * Shows an MCP agent run in the chat in the order it happens: the model's
 * thinking streams into a collapsed row, assistant text streams into a message,
 * each tool call gets its own system line that turns green or red when the
 * result arrives, and text after a tool call starts a new message below it.
 */
public final class McpAgentChatListener implements McpAgent.Listener {

	/** The conversation the run started in; it keeps receiving the run after a tab switch. */
	private final AIChatDisplay.Conversation chat;
	/** Sees streamed text first; returning true means it was a usage limit. */
	private final Predicate<String> limitCheck;
	private final NeuMcpAgentService.Session session;

	private final StringBuilder allText = new StringBuilder();
	private final StringBuilder currentText = new StringBuilder();
	private String currentTextId;
	private final StringBuilder currentThinking = new StringBuilder();
	private String currentThinkingId;
	private final Deque<String[]> pendingTools = new ArrayDeque<>();
	/** Asks the user whether to keep waiting on a silent model; null gives up. */
	private volatile Function<String, CompletableFuture<Boolean>> stallPrompt;

	public McpAgentChatListener(AIChatDisplay.Conversation chat, Predicate<String> limitCheck) {
		this(chat, limitCheck, null);
	}

	public McpAgentChatListener(AIChatDisplay.Conversation chat, Predicate<String> limitCheck,
			NeuMcpAgentService.Session session) {
		this.session = session;
		this.chat = chat;
		this.limitCheck = limitCheck;
	}

	@Override
	public AgentTodos todos() {
		return chat.checklist.todos;
	}

	@Override
	public synchronized void onText(String delta) {
		if (delta == null || delta.isEmpty()) {
			return;
		}
		allText.append(delta);
		currentText.append(delta);
		if (!delta.isBlank()) {
			closeThinking();
		}
		// Hold back whitespace-only openings so tool-call gaps do not leave empty bubbles.
		if (currentTextId == null) {
			if (currentText.toString().isBlank()) {
				return;
			}
			currentTextId = chat.addStreamingMessage(MessageRole.ASSISTANT, "");
		}
		chat.updateMessage(currentTextId, currentText.toString().strip());
		chat.scrollToBottom();
		if (limitCheck != null) {
			limitCheck.test(currentText.toString());
		}
	}

	@Override
	public synchronized void onThinking(String delta) {
		if (delta == null || delta.isEmpty()) {
			return;
		}
		currentThinking.append(delta);
		if (currentThinkingId == null) {
			if (currentThinking.toString().isBlank()) {
				return;
			}
			closeTextOnly();
			currentThinkingId = chat.addThinkingMessage("");
		}
		chat.updateMessage(currentThinkingId, currentThinking.toString().strip());
		chat.scrollToBottom();
	}

	@Override
	public synchronized void onToolCall(String tool, String argumentsPreview) {
		closeText();
		if (AgentTodos.TOOL.equals(tool)) return;
		String content = "Tool: " + tool + (argumentsPreview == null || argumentsPreview.isBlank()
				|| argumentsPreview.equals("{}") ? "" : "\n" + argumentsPreview);
		String id = chat.addStreamingMessage(MessageRole.SYSTEM, content);
		ChatMessage message = chat.getMessage(id);
		if (message != null) {
			message.exportable = false;
		}
		pendingTools.addLast(new String[] { tool, id, content });
		chat.scrollToBottom();
	}

	@Override
	public synchronized void onToolResult(String tool, boolean isError, String resultPreview) {
		onToolResult(tool, isError, resultPreview, List.of());
	}

	@Override
	public synchronized void onToolResult(String tool, boolean isError, String text, List<String> media) {
		if (AgentTodos.TOOL.equals(tool)) return;
		ToolDetails.Result data = ToolDetails.Result.capture(text, media, session == null ? null : session.outputFolder(),
				session == null ? null : session::toolOutput);
		String resultPreview = McpAgent.excerpt(data.text(), McpAgent.TRACE_RESULT_CHARS);
		if (resultPreview.isBlank() && !data.attachments().isEmpty()) {
			resultPreview = data.attachments().size() == 1 ? "1 attachment" : data.attachments().size() + " attachments";
		}
		String[] pending = null;
		for (String[] entry : pendingTools) {
			if (entry[0].equals(tool)) {
				pending = entry;
				break;
			}
		}
		String result = (isError ? "Error: " : "") + resultPreview;
		String suffix = result.isBlank() ? "" : "\n→ " + result;
		String id;
		if (pending == null) {
			closeText();
			id = chat.addMessage(MessageRole.SYSTEM, "Tool: " + tool + suffix);
			markUnexportable(id);
		} else {
			pendingTools.remove(pending);
			id = pending[1];
			chat.updateMessage(id, pending[2] + suffix);
		}
		ChatMessage message = chat.getMessage(id);
		if (message != null) message.toolResult = data;
		chat.setMessageState(id, isError ? MessageState.ERROR : MessageState.COMPLETE);
		chat.scrollToBottom();
	}

	@Override
	public synchronized void onStatus(String status) {
		if (status == null || status.isBlank()) {
			return;
		}
		closeText();
		markUnexportable(chat.addMessage(MessageRole.SYSTEM, status));
	}

	public void setStallPrompt(Function<String, CompletableFuture<Boolean>> stallPrompt) {
		this.stallPrompt = stallPrompt;
	}

	// Not synchronized: it waits on the user while text keeps streaming in.
	@Override
	public CompletableFuture<Boolean> keepWaiting(String message) {
		Function<String, CompletableFuture<Boolean>> prompt = stallPrompt;
		return prompt == null ? null : prompt.apply(message);
	}

	/** Shows the final answer unless it already streamed in. */
	public synchronized void finish(String finalText) {
		closeText();
		closePendingTools(MessageState.COMPLETE);
		String trimmed = finalText == null ? "" : finalText.strip();
		if (!trimmed.isEmpty() && !allText.toString().contains(trimmed)) {
			chat.addMessage(MessageRole.ASSISTANT, trimmed);
		} else if (trimmed.isEmpty() && allText.toString().isBlank()) {
			chat.addMessage(MessageRole.ASSISTANT, "Done.");
		}
		chat.scrollToBottom();
	}

	/** Closes everything after a stop or failure. */
	public synchronized void abort(MessageState state) {
		closeText();
		closePendingTools(state);
	}

	private void closeThinking() {
		if (currentThinkingId != null) {
			chat.setMessageState(currentThinkingId, MessageState.COMPLETE);
		}
		currentThinkingId = null;
		currentThinking.setLength(0);
	}

	/** Completes the streaming text and thinking, so whatever comes next starts below them. */
	private void closeText() {
		closeThinking();
		closeTextOnly();
	}

	private void closeTextOnly() {
		if (currentTextId != null) {
			chat.setMessageState(currentTextId, MessageState.COMPLETE);
		}
		currentTextId = null;
		currentText.setLength(0);
	}

	private void closePendingTools(MessageState state) {
		for (String[] pending : pendingTools) {
			chat.setMessageState(pending[1], state);
		}
		pendingTools.clear();
	}

	private void markUnexportable(String id) {
		ChatMessage message = chat.getMessage(id);
		if (message != null) {
			message.exportable = false;
		}
	}
}
