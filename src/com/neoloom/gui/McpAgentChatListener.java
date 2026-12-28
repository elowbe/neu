package com.neoloom.gui;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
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
public final class McpAgentChatListener implements McpAgent.SubagentListener {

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
	private record Pending(String callId, String tool, String id, String content) {}
	private final Deque<Pending> pendingTools = new ArrayDeque<>();
	private final ChatMessage header;
	private boolean ended;
	/** Asks the user whether to keep waiting on a silent model; null gives up. */
	private volatile Function<String, CompletableFuture<Boolean>> stallPrompt;

	public McpAgentChatListener(AIChatDisplay.Conversation chat, Predicate<String> limitCheck) {
		this(chat, limitCheck, null);
	}

	public McpAgentChatListener(AIChatDisplay.Conversation chat, Predicate<String> limitCheck,
			NeuMcpAgentService.Session session) {
		this(chat, limitCheck, session, null);
	}

	private McpAgentChatListener(AIChatDisplay.Conversation chat, Predicate<String> limitCheck,
			NeuMcpAgentService.Session session, ChatMessage header) {
		this.header = header;
		this.session = session;
		this.chat = chat;
		this.limitCheck = limitCheck;
	}

	@Override
	public synchronized McpAgent.SubagentListener onSubagent(int id, String model, String task,
			Map<String, List<String>> access, Runnable stop) {
		closeText();
		ChatMessage card = chat.addSubagent(id, model, task, access, stop);
		return new McpAgentChatListener(card.subagent.transcript, null, session, card);
	}

	@Override
	public synchronized void onEnd(String answer, Throwable failure) {
		if (ended || header == null) return;
		ended = true;
		MessageState state;
		if (failure instanceof McpAgent.StoppedException) {
			state = MessageState.CANCELLED;
			abort(state);
		} else if (failure != null || answer == null || answer.isBlank()) {
			state = MessageState.ERROR;
			abort(state);
			String error = failure == null ? "Subagent returned no answer." : failure.getMessage();
			if (failure != null && (error == null || error.isBlank())) error = failure.getClass().getSimpleName();
			chat.addErrorMessage(error);
		} else {
			state = MessageState.COMPLETE;
			finish(answer);
		}
		header.subagent.finish(state);
	}

	@Override
	public AgentTodos todos() {
		return chat.checklist.todos;
	}

	@Override
	public void onText(String delta) {
		String text = appendText(delta);
		// A limit can stop the session, which takes the same service lock as child creation.
		if (limitCheck != null && text != null) limitCheck.test(text);
	}

	private synchronized String appendText(String delta) {
		if (ended || delta == null || delta.isEmpty()) {
			return null;
		}
		allText.append(delta);
		currentText.append(delta);
		if (!delta.isBlank()) {
			closeThinking();
		}
		// Hold back whitespace-only openings so tool-call gaps do not leave empty bubbles.
		if (currentTextId == null) {
			if (currentText.toString().isBlank()) {
				return null;
			}
			currentTextId = chat.addStreamingMessage(MessageRole.ASSISTANT, "");
		}
		String text = currentText.toString();
		chat.updateMessage(currentTextId, text.strip());
		chat.scrollToBottom();
		return text;
	}

	@Override
	public synchronized void onThinking(String delta) {
		if (ended || delta == null || delta.isEmpty()) {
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
	public void onToolCall(String tool, String argumentsPreview) {
		onToolStart(null, tool, argumentsPreview);
	}

	private static boolean delegation(String tool) {
		return "spawn_subagent".equals(tool) || "wait_subagent".equals(tool);
	}

	@Override
	public synchronized void onToolStart(String callId, String tool, Object input) {
		if (ended) return;
		closeText();
		if (AgentTodos.TOOL.equals(tool)) return;
		String argumentsPreview = McpAgent.traceArguments(input);
		String content = "Tool: " + tool + (argumentsPreview == null || argumentsPreview.isBlank()
				|| argumentsPreview.equals("{}") ? "" : "\n" + argumentsPreview);
		// The card replaces successful spawns and repeated polls. Surface failed calls as usual.
		if (delegation(tool)) {
			pendingTools.addLast(new Pending(callId, tool, null, content));
			return;
		}
		String id = chat.addStreamingMessage(MessageRole.SYSTEM, content);
		ChatMessage message = chat.getMessage(id);
		if (message != null) {
			message.exportable = false;
			if (header != null && input != null) message.toolInput = input.toString();
		}
		pendingTools.addLast(new Pending(callId, tool, id, content));
		chat.scrollToBottom();
	}

	@Override
	public synchronized void onToolResult(String tool, boolean isError, String resultPreview) {
		onToolResult(tool, isError, resultPreview, List.of());
	}

	@Override
	public void onToolResult(String tool, boolean isError, String text, List<String> media) {
		onToolEnd(null, tool, isError, text, media);
	}

	@Override
	public synchronized void onToolEnd(String callId, String tool, boolean isError, String text, List<String> media) {
		if (ended || AgentTodos.TOOL.equals(tool)) return;
		Pending pending = null;
		for (Pending entry : pendingTools) {
			if (entry.tool().equals(tool) && (callId == null || callId.isBlank() || callId.equals(entry.callId()))) {
				pending = entry;
				break;
			}
		}
		if (pending != null) pendingTools.remove(pending);
		if (delegation(tool) && !isError) return;
		ToolDetails.Result data = ToolDetails.Result.capture(text, media, session == null ? null : session.outputFolder(),
				session == null ? null : session::toolOutput, header != null);
		String resultPreview = McpAgent.excerpt(data.text(), McpAgent.TRACE_RESULT_CHARS);
		if (resultPreview.isBlank() && !data.attachments().isEmpty()) {
			resultPreview = data.attachments().size() == 1 ? "1 attachment" : data.attachments().size() + " attachments";
		}
		String result = (isError ? "Error: " : "") + resultPreview;
		String suffix = result.isBlank() ? "" : "\n→ " + result;
		String id;
		if (pending == null || pending.id() == null) {
			closeText();
			id = chat.addMessage(MessageRole.SYSTEM, (pending == null ? "Tool: " + tool : pending.content()) + suffix);
			markUnexportable(id);
		} else {
			id = pending.id();
			chat.updateMessage(id, pending.content() + suffix);
		}
		ChatMessage message = chat.getMessage(id);
		if (message != null) message.toolResult = data;
		chat.setMessageState(id, isError ? MessageState.ERROR : MessageState.COMPLETE);
		chat.scrollToBottom();
	}

	@Override
	public synchronized void onStatus(String status) {
		if (ended || status == null || status.isBlank()) {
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
		for (Pending pending : pendingTools) {
			if (pending.id() != null) chat.setMessageState(pending.id(), state);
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
