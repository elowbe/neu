package com.neoloom.mcp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/** One backend (Claude Code, Codex, OpenRouter, Ollama, local LFM3) that drives Neu through its MCP server. */
public interface McpAgent {

	/** Receives progress while a run is in flight. Called from worker threads. */
	interface Listener {
		/** A separate stream for one child. Returning null leaves the run headless. */
		default SubagentListener onSubagent(int id, String model, String task, Map<String, List<String>> access, Runnable stop) {
			return null;
		}

		/** Opt in to the live checklist for this run. Headless runs skip it. */
		default AgentTodos todos() {
			return null;
		}

		/** Visible assistant text, in order. */
		void onText(String delta);

		/**
		 * The model's reasoning, in order, for backends that expose it. Never part
		 * of the answer; shown so the user can follow how the model works.
		 */
		default void onThinking(String delta) {
		}

		/** Preserve provider call ids for parallel calls, and the original input for the inspector. */
		default void onToolStart(String callId, String tool, Object input) {
			onToolCall(tool, traceArguments(input));
		}

		default void onToolEnd(String callId, String tool, boolean error, String text, List<String> media) {
			onToolResult(tool, error, text, media);
		}

		/** The agent is about to call a tool. */
		void onToolCall(String tool, String argumentsPreview);

		/** A tool call finished. */
		void onToolResult(String tool, boolean isError, String resultPreview);

		/** The chat can inspect the original result and inline media. Other listeners keep compact traces. */
		default void onToolResult(String tool, boolean isError, String text, List<String> media) {
			onToolResult(tool, isError, excerpt(text, TRACE_RESULT_CHARS));
		}

		/** Something worth telling the user that is not assistant text. */
		default void onStatus(String status) {
		}

		/**
		 * The model has been silent past a timeout; the connection is still open.
		 * Complete with true to keep waiting, false to give up. The future is
		 * cancelled if output resumes or the run stops first, so withdraw the
		 * question then. Null means there is no one to ask, and the run gives up.
		 */
		default CompletableFuture<Boolean> keepWaiting(String message) {
			return null;
		}
	}

	interface SubagentListener extends Listener {
		/** Exactly once, including cancellation before the worker starts. */
		void onEnd(String answer, Throwable failure);
	}

	/**
	 * @param model           "provider:model" as shown in the model picker
	 * @param reasoningEffort the picker's effort value, may be null
	 * @param systemPrompt    standing instructions for the agent
	 * @param prompt          the conversation so far plus the new request
	 * @param endpoint        MCP endpoint URL
	 * @param token           bearer token for this run
	 * @param cancelled       true once the user pressed Stop
	 * @param claudeConfigDir CLAUDE_CONFIG_DIR for Claude Code, null for its default
	 * @param images          images the user attached to this request; the prompt
	 *                        lists their paths too, for backends that cannot take
	 *                        them directly and must use view_image
	 * @param videos          current video attachments requiring a full Codex upload
	 * @param scoped          only use the explicitly scoped MCP tools for this task
	 */
	record Request(String model, String reasoningEffort, String systemPrompt, String prompt, String endpoint,
			String token, BooleanSupplier cancelled, String claudeConfigDir, List<Path> images, List<Path> videos,
			boolean scoped) {

		public Request(String model, String reasoningEffort, String systemPrompt, String prompt, String endpoint,
				String token, BooleanSupplier cancelled, String claudeConfigDir, List<Path> images, List<Path> videos) {
			this(model, reasoningEffort, systemPrompt, prompt, endpoint, token, cancelled, claudeConfigDir, images, videos, false);
		}

		public Request {
			images = images == null ? List.of() : List.copyOf(images);
			videos = videos == null ? List.of() : List.copyOf(videos);
		}

		public Request(String model, String reasoningEffort, String systemPrompt, String prompt, String endpoint,
				String token, BooleanSupplier cancelled, String claudeConfigDir, List<Path> images) {
			this(model, reasoningEffort, systemPrompt, prompt, endpoint, token, cancelled, claudeConfigDir, images, List.of());
		}

		public Request(String model, String reasoningEffort, String systemPrompt, String prompt, String endpoint,
				String token, BooleanSupplier cancelled, String claudeConfigDir) {
			this(model, reasoningEffort, systemPrompt, prompt, endpoint, token, cancelled, claudeConfigDir, null);
		}

		public Request(String model, String reasoningEffort, String systemPrompt, String prompt, String endpoint,
				String token, BooleanSupplier cancelled) {
			this(model, reasoningEffort, systemPrompt, prompt, endpoint, token, cancelled, null, null);
		}
	}

	/** Runs to completion and returns the agent's final message. */
	String run(Request request, Listener listener) throws Exception;

	/** Kills anything the run started. Must be safe to call from any thread. */
	default void cancel() {
	}

	/** Thrown when the user stopped the run. */
	final class StoppedException extends Exception {
		private static final long serialVersionUID = 1L;

		public StoppedException() {
			super("Stopped by the user.");
		}
	}

	/** Maximum length of the compact tool input preview. */
	int TRACE_ARGUMENT_CHARS = 2_400;
	/** Maximum length of the compact tool result preview. */
	int TRACE_RESULT_CHARS = 4_000;

	/**
	 * Tool-call arguments for the trace: a lone script or text argument as is,
	 * so its lines stay readable, otherwise the JSON. Capped at
	 * {@link #TRACE_ARGUMENT_CHARS}.
	 */
	static String traceArguments(Object input) {
		if (!(input instanceof org.json.JSONObject arguments)) {
			return input == null ? "" : excerpt(input.toString(), TRACE_ARGUMENT_CHARS);
		}
		if (arguments.isEmpty()) {
			return "";
		}
		if (arguments.length() <= 2 && arguments.opt("script") instanceof String script) {
			String rest = arguments.length() == 2 ? arguments.keySet().stream().filter(k -> !k.equals("script"))
					.map(k -> k + ": " + arguments.opt(k)).findFirst().orElse("") + "\n" : "";
			return excerpt(rest + script, TRACE_ARGUMENT_CHARS);
		}
		return excerpt(arguments.toString(), TRACE_ARGUMENT_CHARS);
	}

	/** {@code text} cut to {@code max} characters, keeping its line breaks. */
	static String excerpt(String text, int max) {
		if (text == null) {
			return "";
		}
		String trimmed = text.strip();
		return trimmed.length() <= max ? trimmed
				: trimmed.substring(0, max) + "\n… (" + (trimmed.length() - max) + " more characters)";
	}

	static String preview(String text, int max) {
		if (text == null) {
			return "";
		}
		String flat = text.replaceAll("\\s+", " ").trim();
		return flat.length() <= max ? flat : flat.substring(0, max) + "…";
	}
}
