package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicBoolean;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.LoomSettings;
import com.loom.graph.Graph;
import com.loom.ollama.OllamaUtility;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Lightweight regression test. */
public final class OllamaConfiguredUrlTest {
	@Test
	void regression() throws Exception {
		Path appDirectory = Files.createTempDirectory("loom-ollama-settings-");
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		AtomicBoolean listedModels = new AtomicBoolean();
		AtomicBoolean streamedChat = new AtomicBoolean();

		server.createContext("/api/tags", exchange -> {
			listedModels.set(true);
			sendJson(exchange, 200, new JSONObject().put("models",
					new JSONArray().put(new JSONObject().put("name", "configured-model"))));
		});
		server.createContext("/api/chat", exchange -> {
			streamedChat.set(true);
			exchange.getRequestBody().readAllBytes();
			String body = new JSONObject().put("message", new JSONObject().put("content", "configured"))
					.put("done", false) + "\n" + new JSONObject().put("done", true) + "\n";
			sendBytes(exchange, 200, "application/x-ndjson", body.getBytes(StandardCharsets.UTF_8));
		});
		server.start();

		String previousAppDirectory = System.getProperty("app.dir");
		try {
			System.setProperty("app.dir", appDirectory.toString());
			AppDirs.init("OllamaConfiguredUrlTest");
			String configuredUrl = "http://127.0.0.1:" + server.getAddress().getPort();
			Files.writeString(appDirectory.resolve("settings.json"), new JSONObject()
					.put("llm_server_url", configuredUrl + "/")
					.put("ollama_host", "http://localhost:11434")
					.toString(4), StandardCharsets.UTF_8);

			JSONObject models = OllamaListModelsNode.fetchAvailableModels();
			check(listedModels.get(), "model discovery must use the URL in settings.json");
			check("configured-model".equals(models.getJSONArray("models").getJSONObject(0).getString("name")),
					"model discovery response must be returned");
			OllamaChatNode chatNode = new OllamaChatNode(new Graph());
			check(OllamaChatNode.MODEL_OPTION_SOURCE.equals(chatNode.getAttribute("model").options)
						&& OllamaChatNode.MODEL_OPTION_SOURCE.equals(
								chatNode.getAttribute("model").getOptionSource()),
					"Ollama Chat's model input must declare the dynamic Ollama model source");
			JSONObject legacyChat = chatNode.toJSON();
			for (Object value : legacyChat.getJSONArray("attributes")) {
				JSONObject attribute = (JSONObject) value;
				if ("model".equals(attribute.optString("label"))) {
					attribute.remove("options");
					attribute.remove("optionSource");
				}
			}
			OllamaChatNode restoredChat = (OllamaChatNode) Graph.fromJSON(
					new JSONObject().put("nodes", new JSONArray().put(legacyChat))).getNodeList().get(0);
			check(OllamaChatNode.MODEL_OPTION_SOURCE.equals(restoredChat.getAttribute("model").options)
						&& OllamaChatNode.MODEL_OPTION_SOURCE.equals(
								restoredChat.getAttribute("model").getOptionSource()),
					"older saved Ollama Chat nodes must inherit newly declared model-source metadata");

			ChatCompletionResult chat = OllamaChatNode.performStreamingChat(null, "configured-model",
					new JSONArray().put(new JSONObject().put("role", "user").put("content", "hello")),
					new JSONObject(), null, true, new JSONArray(), null);
			check(streamedChat.get(), "streaming chat must use the URL in settings.json");
			check("configured".equals(chat.content), "streamed chat response must be returned");
			check(configuredUrl.equals(OllamaUtility.HOST_URL), "the configured URL must be applied to OllamaUtility");
			check(configuredUrl.equals(LoomSettings.loadOrCreate().getString("ollama_host")),
					"the legacy Ollama setting must stay synchronized with llm_server_url");
		} finally {
			server.stop(0);
			if (previousAppDirectory == null) {
				System.clearProperty("app.dir");
			} else {
				System.setProperty("app.dir", previousAppDirectory);
			}
			try (var paths = Files.walk(appDirectory)) {
				paths.sorted(Comparator.reverseOrder()).forEach(path -> {
					try {
						Files.deleteIfExists(path);
					} catch (IOException e) {
						throw new IllegalStateException(e);
					}
				});
			}
		}

		System.out.println("Ollama configured URL tests passed");
	}

	private static void sendJson(HttpExchange exchange, int status, JSONObject body) throws IOException {
		sendBytes(exchange, status, "application/json", body.toString().getBytes(StandardCharsets.UTF_8));
	}

	private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] body)
			throws IOException {
		exchange.getResponseHeaders().set("Content-Type", contentType);
		exchange.sendResponseHeaders(status, body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
