package com.neoloom.mcp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.localmodels.LocalModelManager;

/**
 * A defensive client for the Ollama HTTP API ({@code /api/chat} and friends).
 * <p>
 * Every request has a deadline; streamed chats additionally watch for a while
 * with no chunks. When a chat passes either limit, the caller is asked whether
 * to keep waiting while the connection stays open; with no one to ask, the
 * request is dropped so a stalled model cannot hang the agent. Errors
 * come back as {@link OllamaException} with a message a user can act on, and
 * failures that happen before any output (server starting, model loading, a
 * dropped connection) are retried with backoff.
 */
public final class OllamaClient {

	/** What /api/show says a model can do. */
	public record ModelInfo(String name, Set<String> capabilities, int contextLength) {
		public boolean supportsTools() {
			// Old servers do not report capabilities; assume tools and let the error
			// path fall back if the model refuses them.
			return capabilities.isEmpty() || capabilities.contains("tools");
		}

		public boolean supportsThinking() {
			return capabilities.contains("thinking");
		}

		public boolean isEmbeddingOnly() {
			return capabilities.contains("embedding") && !capabilities.contains("completion");
		}
	}

	/** The accumulated result of one streamed chat turn. */
	public record ChatResult(String content, String thinking, JSONArray toolCalls, String doneReason,
			int promptTokens, int outputTokens) {
	}

	public static final class OllamaException extends IOException {
		private static final long serialVersionUID = 1L;
		private final int status;
		private final boolean retryable;
		private final boolean stalled;

		OllamaException(String message, int status, boolean retryable) {
			this(message, status, retryable, false);
		}

		OllamaException(String message, int status, boolean retryable, boolean stalled) {
			super(message);
			this.status = status;
			this.retryable = retryable;
			this.stalled = stalled;
		}

		/**
		 * The model went quiet partway through a reply and the wait ran out (the
		 * user was not asked, or did not decline). Usually it was writing a very
		 * long reply, such as a huge tool call, so sending the same request again
		 * would stall again.
		 */
		public boolean stalled() {
			return stalled;
		}

		public int status() {
			return status;
		}

		public boolean retryable() {
			return retryable;
		}

		/** The model rejected the tools field (no tool template). */
		public boolean toolsUnsupported() {
			String lower = String.valueOf(getMessage()).toLowerCase(Locale.ROOT);
			return lower.contains("does not support tools") || lower.contains("tools are not supported");
		}

		/** Ollama rejected the generated call before the agent could dispatch it. */
		public boolean missingGlimmerWrapper() {
			String lower = String.valueOf(getMessage()).toLowerCase(Locale.ROOT);
			return lower.contains("parse glimmer call to ") && lower.contains("missing atem function_calls wrapper");
		}

		/** The model rejected the think field. */
		public boolean thinkingUnsupported() {
			String lower = String.valueOf(getMessage()).toLowerCase(Locale.ROOT);
			return lower.contains("does not support thinking") || lower.contains("think value");
		}
	}

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
	/** Long enough for a large model to load from disk before the first token. */
	private static final Duration FIRST_CHUNK_TIMEOUT = Duration.ofMinutes(10);
	private static final Duration IDLE_CHUNK_TIMEOUT = Duration.ofSeconds(120);
	private static final int MAX_ATTEMPTS = 3;

	private final Supplier<String> baseUrl;
	private final HttpClient http;
	private final Map<String, ModelInfo> modelInfoCache = new ConcurrentHashMap<>();

	/** @param baseUrl e.g. http://localhost:11434, read fresh for every request */
	public OllamaClient(Supplier<String> baseUrl) {
		this.baseUrl = baseUrl;
		this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT)
				.followRedirects(HttpClient.Redirect.NORMAL).build();
	}

	/** Normalizes user-entered hosts: adds a scheme, drops trailing slashes and /api. */
	static String normalizeBaseUrl(String raw) {
		String url = raw == null || raw.isBlank() ? "http://localhost:11434" : raw.trim();
		if (!url.matches("(?i)^https?://.*")) {
			url = "http://" + url;
		}
		url = url.replaceAll("/+$", "");
		if (url.toLowerCase(Locale.ROOT).endsWith("/api")) {
			url = url.substring(0, url.length() - 4);
		}
		return url;
	}

	String base() {
		return normalizeBaseUrl(baseUrl.get());
	}

	/** Server version, or an exception explaining why the server is unreachable. */
	public String version() throws IOException, InterruptedException {
		JSONObject body = getJson("/api/version", Duration.ofSeconds(10));
		return body.optString("version", "unknown");
	}

	/** Strips a provider prefix such as "ollama:". */
	public static String modelName(String model) {
		if (model == null) {
			return "";
		}
		String trimmed = model.trim();
		return trimmed.regionMatches(true, 0, "ollama:", 0, 7) ? trimmed.substring(7).trim() : trimmed;
	}

	public ModelInfo modelInfo(String model) throws IOException, InterruptedException {
		String name = modelName(model);
		ModelInfo cached = modelInfoCache.get(name);
		if (cached != null) {
			return cached;
		}
		JSONObject body = postJson("/api/show", new JSONObject().put("model", name), Duration.ofSeconds(30));
		Set<String> capabilities = new HashSet<>();
		JSONArray reported = body.optJSONArray("capabilities");
		if (reported != null) {
			for (int i = 0; i < reported.length(); i++) {
				capabilities.add(reported.optString(i).toLowerCase(Locale.ROOT));
			}
		}
		int contextLength = 0;
		JSONObject modelInfo = body.optJSONObject("model_info");
		if (modelInfo != null) {
			for (String key : modelInfo.keySet()) {
				if (key.endsWith(".context_length")) {
					contextLength = Math.max(contextLength, modelInfo.optInt(key, 0));
				}
			}
		}
		ModelInfo info = new ModelInfo(name, Set.copyOf(capabilities), contextLength);
		modelInfoCache.put(name, info);
		return info;
	}

	/**
	 * Streams one /api/chat turn. {@code request} is the body without
	 * {@code stream}; content and thinking deltas go to the callbacks as they
	 * arrive.
	 */
	public ChatResult chat(JSONObject request, Consumer<String> onContent, Consumer<String> onThinking,
			BooleanSupplier cancelled) throws IOException, InterruptedException {
		return chat(request, onContent, onThinking, cancelled, null);
	}

	/**
	 * @param keepWaiting asked when Ollama passes a timeout, with a message for the
	 *                    user; its future completes true to keep waiting on the
	 *                    still-open connection, false to give up. It is cancelled
	 *                    if output resumes or the run stops first. Null, or a null
	 *                    future, gives up at once.
	 */
	public ChatResult chat(JSONObject request, Consumer<String> onContent, Consumer<String> onThinking,
			BooleanSupplier cancelled, Function<String, CompletableFuture<Boolean>> keepWaiting)
			throws IOException, InterruptedException {
		JSONObject body = new JSONObject(request.toString());
		body.put("model", modelName(body.optString("model")));
		body.put("stream", true);

		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(base(), body, cancelled)) {
			OllamaException last = null;
			for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
				AtomicBoolean producedOutput = new AtomicBoolean(false);
				try {
					return streamChat(body, onContent, onThinking, cancelled, producedOutput, new StallPrompt(keepWaiting));
				} catch (OllamaException e) {
					// Once text reached the user a retry would duplicate it.
					if (!e.retryable() || producedOutput.get() || attempt == MAX_ATTEMPTS || cancelled.getAsBoolean()) {
						throw e;
					}
					last = e;
					Thread.sleep(1000L * attempt * attempt);
				}
			}
			throw last;
		}
	}

	private ChatResult streamChat(JSONObject body, Consumer<String> onContent, Consumer<String> onThinking,
			BooleanSupplier cancelled, AtomicBoolean producedOutput, StallPrompt stallPrompt)
			throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/api/chat"))
				.header("Content-Type", "application/json").header("Accept", "application/x-ndjson")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();

		HttpResponse<InputStream> response = sendWithDeadline(request, FIRST_CHUNK_TIMEOUT, cancelled, stallPrompt);
		if (response.statusCode() != 200) {
			String text;
			try (InputStream in = response.body()) {
				text = new String(in.readNBytes(64 * 1024), StandardCharsets.UTF_8);
			}
			throw errorFor(response.statusCode(), text, body.optString("model"));
		}

		StringBuilder content = new StringBuilder();
		StringBuilder thinking = new StringBuilder();
		JSONArray toolCalls = new JSONArray();
		String doneReason = null;
		int promptTokens = 0;
		int outputTokens = 0;
		boolean done = false;

		InputStream stream = response.body();
		AtomicLong lastActivity = new AtomicLong(System.nanoTime());
		AtomicBoolean idleKilled = new AtomicBoolean(false);
		AtomicBoolean finished = new AtomicBoolean(false);
		AtomicBoolean gotChunk = new AtomicBoolean(false);
		// BufferedReader.readLine has no timeout, so a watchdog closes the stream when
		// the user presses Stop or gives up on a stalled model; that unblocks the read.
		// While the user decides, the connection stays open and keeps streaming.
		Thread watchdog = new Thread(() -> {
			try {
				while (!finished.get()) {
					Thread.sleep(250);
					if (cancelled.getAsBoolean()) {
						stream.close();
						return;
					}
					Duration limit = gotChunk.get() ? IDLE_CHUNK_TIMEOUT : FIRST_CHUNK_TIMEOUT;
					if (System.nanoTime() - lastActivity.get() <= limit.toNanos()) {
						stallPrompt.dismiss(); // Output resumed while the question was up.
						continue;
					}
					Boolean keep = stallPrompt.poll("Ollama has not sent "
							+ (gotChunk.get() ? "any new output" : "a response") + " for " + describe(limit)
							+ ". The model may still be loading or thinking.\n\nKeep waiting?");
					if (keep == null) {
						continue; // Still deciding.
					}
					if (keep) {
						lastActivity.set(System.nanoTime());
					} else {
						idleKilled.set(true);
						stream.close();
						return;
					}
				}
			} catch (InterruptedException | IOException ignored) {
				// Finished or already closed.
			} finally {
				stallPrompt.dismiss();
			}
		}, "ollama-stream-watchdog");
		watchdog.setDaemon(true);
		watchdog.start();

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				lastActivity.set(System.nanoTime());
				gotChunk.set(true);
				String trimmed = line.trim();
				if (trimmed.isEmpty()) {
					continue;
				}
				JSONObject chunk;
				try {
					chunk = new JSONObject(trimmed);
				} catch (RuntimeException e) {
					continue; // Proxies occasionally inject junk; skip it.
				}
				if (chunk.has("error")) {
					throw errorFor(500, chunk.toString(), body.optString("model"));
				}
				JSONObject message = chunk.optJSONObject("message");
				if (message != null) {
					String thought = message.optString("thinking", "");
					if (!thought.isEmpty()) {
						thinking.append(thought);
						if (onThinking != null) {
							onThinking.accept(thought);
						}
					}
					String text = message.optString("content", "");
					if (!text.isEmpty()) {
						content.append(text);
						producedOutput.set(true);
						if (onContent != null) {
							onContent.accept(text);
						}
					}
					JSONArray calls = message.optJSONArray("tool_calls");
					if (calls != null) {
						for (int i = 0; i < calls.length(); i++) {
							toolCalls.put(calls.get(i));
						}
						producedOutput.set(true);
					}
				}
				if (chunk.optBoolean("done", false)) {
					done = true;
					doneReason = chunk.optString("done_reason", null);
					promptTokens = chunk.optInt("prompt_eval_count", 0);
					outputTokens = chunk.optInt("eval_count", 0);
					break;
				}
			}
		} catch (IOException e) {
			if (cancelled.getAsBoolean()) {
				throw new InterruptedException("Stopped");
			}
			if (idleKilled.get()) {
				String limit = describe(gotChunk.get() ? IDLE_CHUNK_TIMEOUT : FIRST_CHUNK_TIMEOUT);
				if (stallPrompt.declined()) {
					throw new OllamaException("Stopped waiting for Ollama (no output for " + limit + ").", 0, false);
				}
				// Silent after it started is a model mid-reply, not one loading: the same
				// request would stall again, so the agent changes course instead.
				boolean midReply = gotChunk.get();
				throw new OllamaException("Ollama stopped responding (no output for " + limit + ").", 0,
						!producedOutput.get() && !midReply, midReply);
			}
			if (e instanceof OllamaException ollama) {
				throw ollama;
			}
			throw new OllamaException("Lost the connection to Ollama mid-response: " + describe(e), 0,
					!producedOutput.get());
		} finally {
			finished.set(true);
			watchdog.interrupt();
		}

		if (cancelled.getAsBoolean()) {
			throw new InterruptedException("Stopped");
		}
		if (!done) {
			throw new OllamaException("Ollama closed the response before it finished.", 0, !producedOutput.get());
		}
		return new ChatResult(content.toString(), thinking.toString(), toolCalls, doneReason, promptTokens,
				outputTokens);
	}

	/**
	 * Sends with a deadline on the response headers, honoring cancellation. Past
	 * the deadline the user is asked whether to keep waiting on the open request.
	 */
	private HttpResponse<InputStream> sendWithDeadline(HttpRequest request, Duration deadline,
			BooleanSupplier cancelled, StallPrompt stallPrompt) throws IOException, InterruptedException {
		var future = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
		long end = System.nanoTime() + deadline.toNanos();
		try {
			while (true) {
				if (cancelled.getAsBoolean()) {
					future.cancel(true);
					throw new InterruptedException("Stopped");
				}
				try {
					return future.get(250, java.util.concurrent.TimeUnit.MILLISECONDS);
				} catch (java.util.concurrent.TimeoutException e) {
					if (System.nanoTime() <= end) {
						continue;
					}
					Boolean keep = stallPrompt.poll("Ollama has not responded for " + describe(deadline)
							+ ". The model may still be loading.\n\nKeep waiting?");
					if (keep == null) {
						continue;
					}
					if (keep) {
						end = System.nanoTime() + deadline.toNanos();
						continue;
					}
					future.cancel(true);
					if (stallPrompt.declined()) {
						throw new OllamaException(
								"Stopped waiting for Ollama (no response for " + describe(deadline) + ").", 0, false);
					}
					throw new OllamaException("Ollama did not respond within " + describe(deadline)
							+ ". The model may still be loading; try again.", 0, true);
				} catch (java.util.concurrent.ExecutionException e) {
					throw connectionError(e.getCause() == null ? e : e.getCause());
				}
			}
		} finally {
			stallPrompt.dismiss();
		}
	}

	/** "10 minutes", "2 minutes", "45s". */
	static String describe(Duration duration) {
		long seconds = duration.toSeconds();
		if (seconds >= 60 && seconds % 60 == 0) {
			long minutes = seconds / 60;
			return minutes + (minutes == 1 ? " minute" : " minutes");
		}
		return seconds + "s";
	}

	/**
	 * One open "keep waiting?" question at a time. Used by a single thread per
	 * phase: the sender, then the stream watchdog.
	 */
	static final class StallPrompt {
		private final Function<String, CompletableFuture<Boolean>> ask;
		private CompletableFuture<Boolean> pending;
		private volatile boolean declined;

		StallPrompt(Function<String, CompletableFuture<Boolean>> ask) {
			this.ask = ask;
		}

		/**
		 * Asks once, then reports the answer.
		 *
		 * @return null while the user is deciding, true to keep waiting, false to
		 *         give up
		 */
		synchronized Boolean poll(String message) {
			if (pending == null) {
				try {
					pending = ask == null ? null : ask.apply(message);
				} catch (RuntimeException e) {
					pending = null;
				}
				if (pending == null) {
					return false; // No one to ask.
				}
			}
			if (!pending.isDone()) {
				return null;
			}
			boolean keep;
			try {
				keep = Boolean.TRUE.equals(pending.getNow(false));
			} catch (RuntimeException e) {
				keep = false;
			}
			pending = null;
			declined = !keep;
			return keep;
		}

		/** Withdraws an open question, e.g. because output resumed. */
		synchronized void dismiss() {
			if (pending != null) {
				pending.cancel(true);
				pending = null;
			}
		}

		/** True once the user chose to stop waiting. */
		boolean declined() {
			return declined;
		}
	}

	private JSONObject getJson(String path, Duration timeout) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(base() + path)).timeout(timeout).GET().build();
		return sendJson(request, null);
	}

	private JSONObject postJson(String path, JSONObject body, Duration timeout)
			throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(base() + path)).timeout(timeout)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
		return sendJson(request, body.optString("model", null));
	}

	private JSONObject sendJson(HttpRequest request, String model) throws IOException, InterruptedException {
		OllamaException last = null;
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
			try {
				HttpResponse<String> response;
				try {
					response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				} catch (IOException e) {
					throw connectionError(e);
				}
				if (response.statusCode() != 200) {
					throw errorFor(response.statusCode(), response.body(), model);
				}
				try {
					return new JSONObject(response.body());
				} catch (RuntimeException e) {
					throw new OllamaException("Ollama sent a response that is not JSON. Is " + base()
							+ " really an Ollama server?", response.statusCode(), false);
				}
			} catch (OllamaException e) {
				if (!e.retryable() || attempt == MAX_ATTEMPTS) {
					throw e;
				}
				last = e;
				Thread.sleep(500L * attempt * attempt);
			}
		}
		throw last;
	}

	private OllamaException connectionError(Throwable error) {
		if (error instanceof OllamaException ollama) {
			return ollama;
		}
		if (error instanceof ConnectException || error instanceof HttpConnectTimeoutException
				|| error instanceof ClosedChannelException
				|| (error.getCause() instanceof ConnectException)) {
			return new OllamaException("Can't reach Ollama at " + base()
					+ ". Make sure it is running (open the Ollama app or run 'ollama serve'), or change the "
					+ "Ollama URL in Settings.", 0, true);
		}
		if (error instanceof HttpTimeoutException) {
			return new OllamaException("Ollama at " + base() + " timed out.", 0, true);
		}
		return new OllamaException("Ollama request failed: " + describe(error), 0, true);
	}

	/** Turns an Ollama error body into a message that says what to do next. */
	static OllamaException errorFor(int status, String body, String model) {
		String message = body == null ? "" : body.trim();
		try {
			JSONObject json = new JSONObject(message);
			message = json.optString("error", message);
		} catch (RuntimeException ignored) {
			// Plain-text error body.
		}
		if (message.isBlank()) {
			message = "HTTP " + status;
		}
		String lower = message.toLowerCase(Locale.ROOT);
		String name = modelName(model);
		if ((status == 404 && !lower.contains("page not found")) || (lower.contains("model") && lower.contains("not found"))) {
			return new OllamaException("Ollama doesn't have the model '" + name + "'. Download it with 'ollama pull "
					+ name + "', or pick another model.", status, false);
		}
		if (lower.contains("unauthorized") || status == 401 || status == 403) {
			return new OllamaException("Ollama refused the request (" + message
					+ "). Cloud models need 'ollama signin'.", status, false);
		}
		if (lower.contains("requires more system memory") || lower.contains("out of memory")
				|| lower.contains("cudamalloc")) {
			return new OllamaException("The model '" + name + "' doesn't fit in memory: " + message
					+ ". Try a smaller model.", status, false);
		}
		boolean retryable = status == 429 || status == 502 || status == 503 || status == 504
				|| lower.contains("server busy") || lower.contains("try again") || lower.contains("eof");
		return new OllamaException("Ollama error: " + message, status, retryable);
	}

	private static String describe(Throwable error) {
		String message = error.getMessage();
		return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
	}
}
