package com.loom.openrouter;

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
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;

/** Chat completions shared by the graph node and both agent UIs. One client per run. */
public final class OpenRouterClient {
	public static final String BASE_URL = "https://openrouter.ai/api";
	public static final String DEFAULT_MODEL = "openrouter/auto";
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

	private final String baseUrl;
	private final String apiKey;
	private volatile CompletableFuture<HttpResponse<InputStream>> pending;
	private volatile InputStream active;
	private volatile boolean cancelled;

	public OpenRouterClient() {
		this(BASE_URL, null);
	}

	public OpenRouterClient(String baseUrl, String apiKey) {
		this.baseUrl = baseUrl.strip().replaceFirst("/$", "");
		this.apiKey = apiKey;
	}

	private String key() throws IOException {
		if (apiKey != null && !apiKey.isBlank()) return apiKey.strip();
		// Never forward the user's saved key to an endpoint supplied by a graph.
		if (!BASE_URL.equals(baseUrl)) throw new IOException("A custom OpenRouter server needs an explicit apiKey.");
		String key = Env.get("OPENROUTER_API_KEY");
		if (key == null || key.isBlank())
			throw new IOException("Set OPENROUTER_API_KEY in Settings → Runtime → Environment Variables.");
		return key.strip();
	}

	public void cancel() {
		cancelled = true;
		var waiting = pending;
		if (waiting != null) waiting.cancel(true);
		InputStream stream = active;
		if (stream != null) {
			try {
				stream.close();
			} catch (IOException ignored) {
				// Already closed.
			}
		}
	}

	public JSONObject complete(JSONObject body, Consumer<String> text, Consumer<String> reasoning) throws Exception {
		if (cancelled) throw new InterruptedException();
		boolean stream = body.optBoolean("stream");
		String credential = key();
		if (credential.chars().anyMatch(c -> c <= 32 || c >= 127))
			throw new IOException("Invalid characters in the OpenRouter API key.");
		HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/chat/completions"))
				.timeout(Duration.ofMinutes(5)).header("Authorization", "Bearer " + credential)
				.header("Content-Type", "application/json").header("Accept", stream ? "text/event-stream" : "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
		// Stop must work while the upstream model is still waiting to send headers.
		var waiting = HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
		pending = waiting;
		HttpResponse<InputStream> response;
		try {
			if (cancelled) waiting.cancel(true);
			response = waiting.get();
		} finally {
			pending = null;
			if (!waiting.isDone()) waiting.cancel(true);
		}
		try (InputStream input = response.body()) {
			active = input;
			if (cancelled) throw new InterruptedException();
			if (response.statusCode() / 100 != 2) {
				String error = new String(input.readNBytes(8192), StandardCharsets.UTF_8);
				throw new IOException("OpenRouter HTTP " + response.statusCode() + ": " + error);
			}
			if (stream && !response.headers().firstValue("Content-Type").orElse("").contains("application/json")) {
				return readStream(new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8)), text, reasoning);
			}
			JSONObject result = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
			checkError(result);
			JSONObject choice = result.getJSONArray("choices").getJSONObject(0);
			checkError(choice);
			JSONObject message = choice.getJSONObject("message");
			if (stream) {
				if (!message.isNull("reasoning")) reasoning.accept(message.getString("reasoning"));
				if (!message.isNull("content")) text.accept(message.getString("content"));
			}
			return result;
		} catch (IOException error) {
			String message = error.getMessage();
			if (message != null && message.contains(credential))
				throw new IOException(message.replace(credential, "[redacted]"));
			throw error;
		} finally {
			active = null;
		}
	}

	private static void checkError(JSONObject data) throws IOException {
		if (!data.isNull("error")) {
			JSONObject error = data.optJSONObject("error");
			throw new IOException("OpenRouter: " + (error == null ? data.optString("error") : error.optString("message", error.toString())));
		}
		if ("error".equals(data.optString("finish_reason"))) throw new IOException("OpenRouter generation failed.");
	}

	private static final class ToolDelta {
		String id;
		final StringBuilder name = new StringBuilder();
		final StringBuilder arguments = new StringBuilder();

		void append(JSONObject part) {
			id = part.optString("id", id);
			JSONObject fragment = part.optJSONObject("function");
			if (fragment != null) {
				name.append(fragment.optString("name"));
				arguments.append(fragment.optString("arguments"));
			}
		}

		JSONObject toJson() {
			JSONObject function = new JSONObject().put("name", name.toString()).put("arguments", arguments.toString());
			return new JSONObject().put("id", id).put("type", "function").put("function", function);
		}
	}

	/** Reassemble interleaved function deltas by index before any tool is allowed to run. */
	private static JSONObject readStream(BufferedReader reader, Consumer<String> text, Consumer<String> reasoning) throws IOException {
		StringBuilder answer = new StringBuilder();
		StringBuilder thoughts = new StringBuilder();
		JSONArray details = new JSONArray();
		var calls = new TreeMap<Integer, ToolDelta>();
		JSONObject result = new JSONObject();
		String finish = null;
		String line;
		while ((line = reader.readLine()) != null) {
			if (!line.startsWith("data:")) continue;
			String data = line.substring(5).strip();
			if ("[DONE]".equals(data)) break;
			if (data.isEmpty()) continue;
			JSONObject chunk = new JSONObject(data);
			checkError(chunk);
			if (!chunk.isNull("usage")) result.put("usage", chunk.getJSONObject("usage"));
			JSONArray choices = chunk.optJSONArray("choices");
			if (choices == null || choices.isEmpty()) continue;
			JSONObject choice = choices.getJSONObject(0);
			checkError(choice);
			finish = choice.optString("finish_reason", finish);
			JSONObject delta = choice.optJSONObject("delta");
			if (delta == null) continue;
			String thought = delta.optString("reasoning", delta.optString("reasoning_content", ""));
			if (!thought.isEmpty()) {
				thoughts.append(thought);
				reasoning.accept(thought);
			}
			JSONArray blocks = delta.optJSONArray("reasoning_details");
			if (blocks != null) details.putAll(blocks);
			String piece = delta.optString("content", "");
			if (!piece.isEmpty()) {
				answer.append(piece);
				text.accept(piece);
			}
			JSONArray parts = delta.optJSONArray("tool_calls");
			for (int i = 0; parts != null && i < parts.length(); i++) {
				JSONObject part = parts.getJSONObject(i);
				calls.computeIfAbsent(part.optInt("index", i), ignored -> new ToolDelta()).append(part);
			}
		}
		if (finish == null) throw new IOException("OpenRouter stream ended before the reply was complete.");
		JSONObject message = new JSONObject().put("role", "assistant").put("content", answer.toString());
		if (!thoughts.isEmpty()) message.put("reasoning", thoughts.toString());
		if (!details.isEmpty()) message.put("reasoning_details", details);
		JSONArray toolCalls = new JSONArray();
		for (ToolDelta call : calls.values()) toolCalls.put(call.toJson());
		if (!toolCalls.isEmpty()) message.put("tool_calls", toolCalls);
		return result.put("choices", new JSONArray().put(new JSONObject().put("message", message).put("finish_reason", finish)));
	}
}
