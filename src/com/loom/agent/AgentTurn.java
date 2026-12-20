package com.loom.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.neo.ChatlogDisplay;

/**
 * Runs one user message through a provider and writes the answer into the session's
 * chatlog as it streams: assistant text and reasoning, one tool card per tool call
 * (with the result's media attached), and an error note when the run fails.
 * <p>
 * Chatlog edits go through {@link ChatlogDisplay#editSessionChatlog}, which holds the
 * display lock; this object's own lock is only ever taken inside it.
 */
final class AgentTurn implements AgentEvents {

	/** Notified around tool calls, for the display's tool activity. */
	interface ToolObserver {
		void onToolStarted(String tool);

		void onToolFinished(String tool, AgentToolResult result, long durationMs);
	}

	private final ChatlogDisplay chat;
	private final String sessionId;
	private final AgentProviderType providerType;
	private final String model;
	private final AgentProvider provider;
	private final AgentToolExecutor executor;
	private final Consumer<String> status;
	private final ToolObserver toolObserver;
	private final Set<Thread> toolThreads = ConcurrentHashMap.newKeySet();
	private final List<JSONObject> pendingTools = new ArrayList<>();
	private final CountDownLatch done = new CountDownLatch(1);
	private volatile boolean cancelled;

	/** Assistant message receiving streamed text, or null until the next text arrives. */
	private JSONObject current;
	/** Assistant message that parallel tool calls attach to. */
	private JSONObject toolOwner;
	private boolean textSinceTool;
	private String lastText = "";

	AgentTurn(ChatlogDisplay chat, String sessionId, AgentProviderType providerType, String model,
			AgentToolExecutor executor, Consumer<String> status, ToolObserver toolObserver) {
		this.chat = chat;
		this.sessionId = sessionId;
		this.providerType = providerType;
		this.model = model;
		this.provider = providerType.create();
		this.executor = executor;
		this.status = status;
		this.toolObserver = toolObserver;
	}

	/** Runs the request; never throws. Returns the last answer text. */
	String execute(AgentRequest request) {
		status.accept(providerType == AgentProviderType.OLLAMA ? "Thinking…" : "Starting " + providerType.label + "…");
		try {
			String finalText = provider.run(request, this);
			boolean streamed;
			synchronized (this) {
				streamed = textSinceTool;
			}
			if (!cancelled && finalText != null && !finalText.isBlank() && !streamed) {
				onText(finalText);
			}
		} catch (AgentProvider.CancelledException e) {
			// Reported by markStopped below.
		} catch (Exception e) {
			if (!cancelled) {
				appendError(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
			}
		} catch (Error e) {
			appendError(e.toString());
			throw e;
		} finally {
			if (cancelled) {
				markStopped();
			}
			status.accept(null);
			done.countDown();
		}
		synchronized (this) {
			return lastText;
		}
	}

	void cancel() {
		cancelled = true;
		provider.cancel();
		for (Thread thread : toolThreads) {
			thread.interrupt();
		}
	}

	boolean awaitDone(long millis) {
		try {
			return done.await(millis, TimeUnit.MILLISECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	@Override
	public boolean isCancelled() {
		return cancelled;
	}

	@Override
	public void onText(String delta) {
		if (cancelled || delta == null || delta.isEmpty()) {
			return;
		}
		edit(log -> {
			if (current == null) {
				String trimmed = delta.stripLeading();
				if (trimmed.isEmpty()) {
					return;
				}
				current = newAssistant(log);
				appendField(current, "content", trimmed);
			} else {
				appendField(current, "content", delta);
			}
			textSinceTool = true;
			lastText = current.optString("content");
		});
		status.accept("Writing…");
	}

	@Override
	public void onReasoning(String delta) {
		if (cancelled || delta == null || delta.isEmpty()) {
			return;
		}
		edit(log -> {
			if (current == null) {
				current = newAssistant(log);
			}
			appendField(current, "reasoning", delta);
		});
		status.accept("Thinking…");
	}

	@Override
	public AgentToolResult callTool(String name, JSONObject arguments) {
		if (cancelled) {
			return AgentToolResult.error("Stopped by the user.");
		}
		String callId = "call_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
		JSONObject args = arguments == null ? new JSONObject() : arguments;
		JSONObject toolMessage = new JSONObject().put("role", "tool").put("tool_call_id", callId).put("name", name)
				.put("arguments", args).put("content", "Running…").put("agentPending", true);
		edit(log -> {
			JSONObject owner;
			if (current != null) {
				owner = current;
				current = null;
			} else if (toolOwner != null && !textSinceTool) {
				owner = toolOwner;
			} else {
				owner = newAssistant(log);
			}
			toolOwner = owner;
			textSinceTool = false;
			JSONArray calls = owner.optJSONArray("tool_calls");
			if (calls == null) {
				calls = new JSONArray();
				owner.put("tool_calls", calls);
			}
			calls.put(new JSONObject().put("id", callId).put("type", "function").put("function",
					new JSONObject().put("name", name).put("arguments", args.toString())));
			log.put(toolMessage);
			pendingTools.add(toolMessage);
		});
		status.accept("Running " + name + "…");
		if (toolObserver != null) {
			toolObserver.onToolStarted(name);
		}

		Thread thread = Thread.currentThread();
		toolThreads.add(thread);
		long start = System.nanoTime();
		AgentToolResult result;
		try {
			result = executor == null ? AgentToolResult.error("No tool handler is connected.")
					: executor.execute(new AgentToolCall(callId, name, args, sessionId, providerType.id, model));
			if (result == null) {
				result = AgentToolResult.from(null);
			}
		} catch (InterruptedException e) {
			result = AgentToolResult.error("Stopped by the user.");
		} catch (Exception e) {
			result = AgentToolResult.error(name + " failed: " + (e.getMessage() == null ? e : e.getMessage()));
		} finally {
			toolThreads.remove(thread);
			// The interrupt was for the tool wait only; the provider keeps going.
			Thread.interrupted();
		}
		if (cancelled) {
			result = AgentToolResult.error("Stopped by the user.");
		}
		long durationMs = (System.nanoTime() - start) / 1_000_000;
		AgentToolResult finished = result;
		edit(log -> {
			toolMessage.remove("agentPending");
			pendingTools.remove(toolMessage);
			String text = finished.displayText();
			toolMessage.put("content", text.isBlank() ? (finished.attachmentsJson().isEmpty() ? "(no output)" : "")
					: text);
			toolMessage.put("modelContent", finished.modelText());
			toolMessage.put("response", finished.toJson());
			toolMessage.put("isError", finished.isError());
			toolMessage.put("durationMs", durationMs);
			JSONArray attachments = finished.attachmentsJson();
			if (!attachments.isEmpty()) {
				toolMessage.put("attachments", attachments);
			}
		});
		if (toolObserver != null) {
			toolObserver.onToolFinished(name, finished, durationMs);
		}
		if (!cancelled) {
			status.accept("Thinking…");
		}
		return finished;
	}

	private JSONObject newAssistant(JSONArray log) {
		JSONObject message = new JSONObject().put("role", "assistant").put("content", "");
		if (model != null && !model.isBlank()) {
			message.put("model", model);
		}
		log.put(message);
		return message;
	}

	private static void appendField(JSONObject message, String key, String delta) {
		message.put(key, message.optString(key, "") + delta);
	}

	private void appendError(String text) {
		edit(log -> log.put(new JSONObject().put("role", "assistant").put("content", "⚠️ " + text)
				.put(AgentTranscript.LOCAL_FLAG, true).put("agentError", true)));
	}

	private void markStopped() {
		edit(log -> {
			for (JSONObject tool : pendingTools) {
				tool.remove("agentPending");
				tool.put("content", "Stopped by the user.");
				tool.put("isError", true);
			}
			pendingTools.clear();
		});
	}

	/** Applies a chatlog edit; a closed session cancels the run. */
	private void edit(Consumer<JSONArray> change) {
		boolean open = chat.editSessionChatlog(sessionId, log -> {
			synchronized (this) {
				change.accept(log);
			}
		});
		if (!open && !cancelled) {
			cancel();
		}
	}
}
