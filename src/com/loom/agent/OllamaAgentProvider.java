package com.loom.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.LoomSettings;
import com.loom.agent.stats.AgentStats;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;

/** Ollama's /api/chat with native tool calling, streamed. */
public final class OllamaAgentProvider implements AgentProvider {

	/** Model turns per user message; stops a model that keeps calling tools forever. */
	private static final int MAX_STEPS = 40;
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	private volatile InputStream activeStream;
	private volatile boolean cancelled;
	private String baseUrl;

	@Override
	public void cancel() {
		cancelled = true;
		InputStream stream = activeStream;
		if (stream != null) {
			try {
				stream.close();
			} catch (IOException ignored) {
				// Closing is the cancellation; nothing more to do.
			}
		}
	}

	/** Base URL of the configured Ollama server, without a trailing slash. */
	public static String host() {
		String host;
		try {
			host = LoomSettings.applyConfiguredOllamaUrl();
		} catch (RuntimeException e) {
			host = OllamaUtility.HOST_URL;
		}
		if (host == null || host.isBlank()) {
			host = "http://localhost:11434";
		}
		host = host.trim();
		while (host.endsWith("/")) {
			host = host.substring(0, host.length() - 1);
		}
		return host.endsWith("/api") ? host.substring(0, host.length() - 4) : host;
	}

	/** Installed model names, newest first as Ollama reports them. */
	public static List<String> listModels() throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(host() + "/api/tags")).timeout(Duration.ofSeconds(5))
				.GET().build();
		HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() / 100 != 2) {
			throw new IOException("Ollama returned " + response.statusCode());
		}
		JSONArray models = new JSONObject(response.body()).optJSONArray("models");
		List<String> names = new ArrayList<>();
		for (int i = 0; models != null && i < models.length(); i++) {
			JSONObject model = models.optJSONObject(i);
			if (model != null && !model.optString("name").isBlank()) {
				names.add(model.optString("name"));
			}
		}
		return names;
	}

	@Override
	public String run(AgentRequest request, AgentEvents events) throws Exception {
		baseUrl = host();
		String model = request.model();
		if (model == null || model.isBlank()) {
			List<String> installed = listModels();
			if (installed.isEmpty()) {
				throw new IOException("No Ollama models are installed. Pull one (e.g. `ollama pull qwen3`) first.");
			}
			model = installed.get(0);
		}

		JSONArray messages = new JSONArray();
		if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
			messages.put(new JSONObject().put("role", "system").put("content", request.systemPrompt()));
		}
		for (JSONObject message : AgentTranscript.modelMessages(request.history())) {
			appendMessage(messages, message);
		}
		appendMessage(messages, request.userMessage());

		JSONArray tools = new JSONArray();
		for (AgentTool tool : request.tools()) {
			tools.put(tool.toFunctionJson());
		}

		Object think = thinkValue(AgentProviderType.OLLAMA.normalizeEffort(request.effort()));
		int budget = Math.max(0, request.maxThinkingTokens());
		for (int step = 0; step < MAX_STEPS; step++) {
			checkCancelled(events);
			StringBuilder content = new StringBuilder();
			StringBuilder thinking = new StringBuilder();
			JSONArray toolCalls = new JSONArray();
			boolean cut;
			while (true) {
				JSONObject body = body(model, messages, tools, think, request.ollamaOptions());
				try {
					cut = stream(body, events, content, thinking, toolCalls, budget);
					break;
				} catch (ThinkRejectedException e) {
					// The model cannot take this think value: levels fall back to on, on to unset.
					if (think == null || content.length() > 0 || thinking.length() > 0) {
						throw e;
					}
					think = think instanceof String level && !"off".equals(level) ? Boolean.TRUE : null;
				}
			}
			if (cut) {
				// Out of thinking budget: hand the reasoning back and ask for the answer without more.
				checkCancelled(events);
				JSONArray followUp = new JSONArray();
				for (int i = 0; i < messages.length(); i++) {
					followUp.put(messages.get(i));
				}
				followUp.put(new JSONObject().put("role", "system").put("content",
						"Your thinking budget is used up. Your reasoning so far:\n<reasoning>\n" + thinking
								+ "\n</reasoning>\nDo not think any further; give your answer or call a tool now."));
				JSONObject body = body(model, followUp, tools, think == null ? null : Boolean.FALSE,
						request.ollamaOptions());
				try {
					stream(body, events, content, new StringBuilder(), toolCalls, 0);
				} catch (ThinkRejectedException e) {
					stream(body(model, followUp, tools, null, request.ollamaOptions()), events, content,
							new StringBuilder(), toolCalls, 0);
				}
			}

			JSONObject assistant = new JSONObject().put("role", "assistant").put("content", content.toString());
			if (thinking.length() > 0) {
				assistant.put("thinking", thinking.toString());
			}
			if (toolCalls.isEmpty()) {
				return null;
			}
			assistant.put("tool_calls", toolCalls);
			messages.put(assistant);
			for (int i = 0; i < toolCalls.length(); i++) {
				checkCancelled(events);
				JSONObject function = toolCalls.getJSONObject(i).optJSONObject("function");
				String name = function == null ? "" : function.optString("name");
				Object rawArgs = function == null ? null : function.opt("arguments");
				JSONObject args = rawArgs instanceof JSONObject object ? object
						: rawArgs == null ? new JSONObject() : parseArguments(rawArgs.toString());
				AgentToolResult result = events.callTool(name, args);
				JSONObject toolMessage = new JSONObject().put("role", "tool").put("tool_name", name).put("content",
						result.modelText());
				JSONArray images = encodeImages(result.imageSources());
				if (!images.isEmpty()) {
					toolMessage.put("images", images);
				}
				messages.put(toolMessage);
			}
		}
		throw new IOException("Stopped after " + MAX_STEPS + " tool rounds without a final answer.");
	}

	private static JSONObject body(String model, JSONArray messages, JSONArray tools, Object think,
			JSONObject options) {
		JSONObject body = new JSONObject().put("model", model).put("messages", messages).put("stream", true);
		if (!tools.isEmpty()) {
			body.put("tools", tools);
		}
		if (think != null) {
			body.put("think", think);
		}
		if (options != null && !options.isEmpty()) {
			body.put("options", options);
		}
		return body;
	}

	/** Ollama's think value for an effort: false, a level, or null to leave it to the model. */
	private static Object thinkValue(String effort) {
		if (effort == null) {
			return null;
		}
		return "off".equals(effort) ? Boolean.FALSE : effort;
	}

	/**
	 * Streams one model reply. With a {@code thinkingBudget} above 0 the stream is
	 * stopped once about that many thinking tokens (streamed chunks) arrive before any
	 * answer text.
	 *
	 * @return true if the reply was cut off for exceeding the thinking budget
	 */
	private boolean stream(JSONObject body, AgentEvents events, StringBuilder content, StringBuilder thinking,
			JSONArray toolCalls, int thinkingBudget) throws Exception {
		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(baseUrl, body)) {
			return sendStream(body, events, content, thinking, toolCalls, thinkingBudget);
		}
	}

	private boolean sendStream(JSONObject body, AgentEvents events, StringBuilder content, StringBuilder thinking,
			JSONArray toolCalls, int thinkingBudget) throws Exception {
		HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + "/api/chat"))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
		HttpResponse<InputStream> response;
		try {
			response = HTTP.send(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
		} catch (IOException e) {
			throw new IOException("Could not reach Ollama at " + baseUrl + ": " + e.getMessage(), e);
		}
		activeStream = response.body();
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
			if (response.statusCode() / 100 != 2) {
				StringBuilder error = new StringBuilder();
				String line;
				while ((line = reader.readLine()) != null) {
					error.append(line);
				}
				String message = errorMessage(error.toString(), response.statusCode());
				if (body.has("think") && message.toLowerCase(java.util.Locale.ROOT).contains("think")) {
					throw new ThinkRejectedException(message);
				}
				throw new IOException("Ollama: " + message);
			}
			int thinkingChunks = 0;
			String line;
			while ((line = reader.readLine()) != null) {
				checkCancelled(events);
				if (line.isBlank()) {
					continue;
				}
				JSONObject chunk = new JSONObject(line);
				if (chunk.has("error")) {
					throw new IOException("Ollama: " + chunk.optString("error"));
				}
				JSONObject message = chunk.optJSONObject("message");
				if (message != null) {
					String thought = message.optString("thinking", "");
					if (!thought.isEmpty()) {
						thinking.append(thought);
						events.onReasoning(thought);
						thinkingChunks++;
					}
					String piece = message.optString("content", "");
					if (!piece.isEmpty()) {
						content.append(piece);
						events.onText(piece);
					}
					JSONArray calls = message.optJSONArray("tool_calls");
					for (int i = 0; calls != null && i < calls.length(); i++) {
						toolCalls.put(calls.get(i));
					}
				}
				if (chunk.optBoolean("done", false)) {
					AgentStats.tokens("ollama:" + body.optString("model"), chunk.optLong("prompt_eval_count"),
							0, 0, 0, chunk.optLong("eval_count"));
					break;
				}
				if (thinkingBudget > 0 && thinkingChunks >= thinkingBudget && content.length() == 0
						&& toolCalls.isEmpty()) {
					return true;
				}
			}
			return false;
		} catch (IOException e) {
			checkCancelled(events);
			throw e;
		} finally {
			activeStream = null;
		}
	}

	/** Ollama refused the request's think value for this model. */
	private static final class ThinkRejectedException extends IOException {
		private static final long serialVersionUID = 1L;

		ThinkRejectedException(String message) {
			super("Ollama: " + message);
		}
	}

	private void checkCancelled(AgentEvents events) throws CancelledException {
		if (cancelled || events.isCancelled()) {
			throw new CancelledException();
		}
	}

	private static void appendMessage(JSONArray messages, JSONObject message) {
		String role = AgentTranscript.role(message);
		switch (role) {
		case "user" -> {
			JSONObject out = new JSONObject().put("role", "user").put("content", AgentTranscript.userText(message));
			JSONArray images = encodeImages(AgentTranscript.imageSources(message));
			if (!images.isEmpty()) {
				out.put("images", images);
			}
			messages.put(out);
		}
		case "tool", "function" -> {
			JSONObject out = new JSONObject().put("role", "tool").put("tool_name", message.optString("name", "tool"))
					.put("content", AgentTranscript.toolText(message));
			messages.put(out);
		}
		case "system", "developer" -> messages.put(new JSONObject().put("role", "system").put("content",
				AgentTranscript.assistantText(message)));
		default -> {
			JSONObject out = new JSONObject().put("role", "assistant").put("content",
					AgentTranscript.assistantText(message));
			List<JSONObject> calls = AgentTranscript.toolCalls(message);
			if (!calls.isEmpty()) {
				JSONArray toolCalls = new JSONArray();
				for (JSONObject call : calls) {
					toolCalls.put(new JSONObject().put("function", new JSONObject().put("name", call.optString("name"))
							.put("arguments", call.optJSONObject("arguments"))));
				}
				out.put("tool_calls", toolCalls);
			}
			messages.put(out);
		}
		}
	}

	private static JSONArray encodeImages(List<String> sources) {
		JSONArray images = new JSONArray();
		for (String source : sources) {
			AgentMedia.EncodedImage image = AgentMedia.encodeForModel(source);
			if (image != null) {
				images.put(image.base64());
			}
		}
		return images;
	}

	private static JSONObject parseArguments(String text) {
		try {
			return new JSONObject(text);
		} catch (RuntimeException e) {
			return new JSONObject();
		}
	}

	private static String errorMessage(String body, int status) {
		try {
			return new JSONObject(body).optString("error", body);
		} catch (RuntimeException e) {
			return body.isBlank() ? "HTTP " + status : body;
		}
	}
}
