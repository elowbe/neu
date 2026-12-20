package com.loom.agent;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.LoomSettings;
import com.sun.net.httpserver.HttpServer;

/** Lightweight regression tests. */
public final class AgentChatProvidersTest {
	@Test
	void regression() throws Exception {
		System.setProperty("app.dir", Files.createTempDirectory("loom-agent-test").toString());
		parsesToolDefinitions();
		normalizesToolResults();
		rendersTranscripts();
		servesToolsOverMcp();
		parsesClaudeStream();
		parsesCodexStream();
		runsOllamaToolLoop();
		System.out.println("Agent chat provider tests passed");
	}

	private static void parsesToolDefinitions() {
		List<AgentTool> tools = AgentTool.parseAll(new JSONArray()
				.put(new JSONObject().put("name", "plain").put("description", "Plain").put("parameters",
						new JSONObject().put("type", "object").put("properties",
								new JSONObject().put("x", new JSONObject().put("type", "string")))))
				.put(new JSONObject().put("type", "function").put("function",
						new JSONObject().put("name", "openai_style").put("description", "OpenAI")))
				.put(new JSONObject().put("name", "anthropic").put("input_schema",
						new JSONObject().put("type", "object")))
				.put(new JSONObject().put("name", "mcp-style").put("inputSchema", new JSONObject())));
		check(tools.size() == 4, "all four tool shapes parse");
		check(tools.get(0).inputSchema().getJSONObject("properties").has("x"), "parameters are kept");
		check("OpenAI".equals(tools.get(1).description()), "OpenAI wrapper is unwrapped");
		check(tools.get(1).inputSchema().has("properties"), "missing schema becomes an empty object schema");
		check("object".equals(tools.get(3).inputSchema().optString("type")), "schema type defaults to object");
		check(tools.get(0).toFunctionJson().getJSONObject("function").getString("name").equals("plain"),
				"function JSON form");

		check(AgentTool.parseAll("{\"tools\":[{\"name\":\"a\"}]}").size() == 1, "{tools:[...]} text parses");
		check(AgentTool.parseAll("").isEmpty() && AgentTool.parseAll(null).isEmpty(), "blank means no tools");
		expectFailure(() -> AgentTool.parseAll("[{\"name\":\"bad name\"}]"), "letters, digits");
		expectFailure(() -> AgentTool.parseAll("[{\"name\":\"a\"},{\"name\":\"a\"}]"), "defined twice");
		expectFailure(() -> AgentTool.parseAll("not json"), "not valid JSON");
	}

	private static void normalizesToolResults() throws Exception {
		AgentToolResult text = AgentToolResult.from("hello");
		check(text.parts().size() == 1 && text.parts().get(0).kind() == AgentToolResult.Kind.TEXT, "string -> text");
		check("hello".equals(text.modelText()) && !text.isError(), "text model view");

		File png = File.createTempFile("agent-result", ".png");
		ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", png);
		AgentToolResult pathImage = AgentToolResult.from(png.getAbsolutePath());
		check(pathImage.parts().get(0).kind() == AgentToolResult.Kind.IMAGE, "existing image path -> image");
		check(pathImage.imageSources().contains(png.getAbsolutePath()), "local images are offered to the model");
		check(pathImage.attachmentsJson().getJSONObject(0).getString("type").equals("image"), "image attachment");

		String base64 = Base64.getEncoder().encodeToString(Files.readAllBytes(png.toPath()));
		AgentToolResult inline = AgentToolResult
				.from(new JSONObject().put("type", "image").put("data", base64).put("mimeType", "image/png"));
		String saved = inline.parts().get(0).source();
		check(saved != null && new File(saved).isFile() && saved.endsWith(".png"), "base64 image is saved to a file");

		AgentToolResult buffered = AgentToolResult.from(new BufferedImage(3, 3, BufferedImage.TYPE_INT_ARGB));
		check(buffered.parts().get(0).kind() == AgentToolResult.Kind.IMAGE
				&& new File(buffered.parts().get(0).source()).isFile(), "BufferedImage is saved");

		AgentToolResult link = AgentToolResult
				.from(new JSONObject().put("type", "link").put("url", "https://example.com/doc").put("title", "Doc"));
		check(link.modelText().contains("https://example.com/doc") && link.modelText().contains("Doc"), "link text");
		check(link.attachmentsJson().getJSONObject(0).getString("url").equals("https://example.com/doc"),
				"link becomes a clickable attachment");
		check(AgentToolResult.from("https://example.com/page").parts().get(0).kind() == AgentToolResult.Kind.LINK,
				"bare URL -> link");
		check(AgentToolResult.from("https://example.com/clip.mp4").parts().get(0).kind() == AgentToolResult.Kind.VIDEO,
				"media URL -> media");

		AgentToolResult data = AgentToolResult.from(new JSONObject().put("temperature", 21).put("unit", "C"));
		check(data.parts().get(0).kind() == AgentToolResult.Kind.JSON && data.modelText().contains("\"temperature\""),
				"plain object -> structured data");

		AgentToolResult multi = AgentToolResult.from(new JSONObject().put("content", new JSONArray()
				.put(new JSONObject().put("type", "text").put("text", "Here you go"))
				.put(new JSONObject().put("type", "audio").put("source", "/tmp/missing.mp3"))));
		check(multi.parts().size() == 2 && multi.parts().get(1).kind() == AgentToolResult.Kind.AUDIO, "content parts");
		check(multi.modelText().contains("[audio: /tmp/missing.mp3]"), "media are described to the model");
		check(multi.displayText().equals("Here you go"), "tool card shows the text, media render separately");

		AgentToolResult mixed = AgentToolResult.from(new JSONArray().put(new JSONObject().put("type", "text")
				.put("text", "Made it")).put(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)));
		check(mixed.parts().size() == 2 && mixed.parts().get(1).kind() == AgentToolResult.Kind.IMAGE,
				"arrays mixing parts and images keep the image");

		check(AgentToolResult.from(new JSONObject().put("type", "error").put("text", "boom")).isError(), "error part");
		check(AgentToolResult.from(new JSONObject().put("content", new JSONArray()).put("isError", true)).isError(),
				"isError flag");
		check(AgentToolResult.from(new JSONObject().put("type", "image")).isError(), "media without a source");
		check(AgentToolResult.from(null).modelText().equals("(no output)"), "null result");
		check(AgentToolResult.from("{\"type\":\"text\",\"text\":\"json text\"}").modelText().equals("json text"),
				"JSON text is parsed");
	}

	private static void rendersTranscripts() {
		JSONArray history = new JSONArray()
				.put(new JSONObject().put("role", "user").put("content", "Draw a cat <image1>").put("attachments",
						new JSONArray().put(new JSONObject().put("type", "image").put("path", "/tmp/cat.png")
								.put("ref", "image1"))))
				.put(new JSONObject().put("role", "assistant").put("content", "").put("tool_calls",
						new JSONArray().put(new JSONObject().put("id", "c1").put("function",
								new JSONObject().put("name", "draw").put("arguments", "{\"what\":\"cat\"}")))))
				.put(new JSONObject().put("role", "tool").put("name", "draw").put("content", "card text")
						.put("modelContent", "model text"))
				.put(new JSONObject().put("role", "assistant").put("content", "⚠️ failed")
						.put(AgentTranscript.LOCAL_FLAG, true));
		String rendered = AgentTranscript.render(history);
		check(rendered.contains("<image1> image: /tmp/cat.png"), "attachments are listed with paths");
		check(rendered.contains("(called tool draw {\"what\":\"cat\"})"), "tool calls are rendered");
		check(rendered.contains("model text") && !rendered.contains("card text"), "tools show what the model read");
		check(!rendered.contains("failed"), "local error notes are not sent to the model");
	}

	private static void servesToolsOverMcp() throws Exception {
		AgentToolServer server = AgentToolServer.shared();
		List<String> calls = new CopyOnWriteArrayList<>();
		File png = File.createTempFile("agent-mcp", ".png");
		ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", png);
		AgentEvents events = new RecordingEvents(calls, AgentToolResult.from(new JSONObject().put("content",
				new JSONArray().put(new JSONObject().put("type", "text").put("text", "made it"))
						.put(new JSONObject().put("type", "image").put("source", png.getAbsolutePath())))));
		String token = server.register(AgentTool.parseAll("[{\"name\":\"make\",\"description\":\"Makes\"}]"), events);
		HttpClient http = HttpClient.newHttpClient();
		try {
			JSONObject init = rpc(http, server, token, null, "initialize",
					new JSONObject().put("protocolVersion", "2025-06-18"));
			check("2025-06-18".equals(init.getJSONObject("result").getString("protocolVersion")), "initialize");
			JSONObject list = rpc(http, server, token, null, "tools/list", new JSONObject());
			check(list.getJSONObject("result").getJSONArray("tools").getJSONObject(0).getString("name").equals("make"),
					"tools/list");
			JSONObject call = rpc(http, server, token, null, "tools/call",
					new JSONObject().put("name", "make").put("arguments", new JSONObject().put("n", 2)));
			JSONArray content = call.getJSONObject("result").getJSONArray("content");
			check(content.getJSONObject(0).getString("text").contains("made it"), "tool text result");
			check("image".equals(content.getJSONObject(1).getString("type")), "tool images are sent as image blocks");
			check(calls.size() == 1 && calls.get(0).equals("make {\"n\":2}"), "tool call reached the run's events");
			JSONObject stateless = rpc(http, server, token, null, "tools/list", new JSONObject().put("_meta",
					new JSONObject().put("io.modelcontextprotocol/protocolVersion", "2026-07-28")));
			check("complete".equals(stateless.getJSONObject("result").optString("resultType")), "stateless clients");
			JSONObject unknown = rpc(http, server, token, null, "tools/call", new JSONObject().put("name", "nope"));
			check(unknown.has("error"), "unknown tools are refused");

			HttpResponse<String> noToken = post(http, server, "wrong", null, "{\"jsonrpc\":\"2.0\",\"id\":1,"
					+ "\"method\":\"tools/list\"}");
			check(noToken.statusCode() == 401, "bad tokens are refused");
			HttpResponse<String> foreign = post(http, server, token, "https://evil.example", "{\"jsonrpc\":\"2.0\","
					+ "\"id\":1,\"method\":\"tools/list\"}");
			check(foreign.statusCode() == 403, "foreign origins are refused");
		} finally {
			server.unregister(token);
		}
		HttpResponse<String> revoked = post(http, server, token, null, "{\"jsonrpc\":\"2.0\",\"id\":1,"
				+ "\"method\":\"tools/list\"}");
		check(revoked.statusCode() == 401, "tokens are revoked when the run ends");
	}

	private static void parsesClaudeStream() {
		List<String> text = new ArrayList<>();
		List<String> thinking = new ArrayList<>();
		AgentEvents events = new RecordingEvents(new ArrayList<>(), null) {
			@Override
			public void onText(String delta) {
				text.add(delta);
			}

			@Override
			public void onReasoning(String delta) {
				thinking.add(delta);
			}
		};
		ClaudeCodeAgentProvider.Parser parser = new ClaudeCodeAgentProvider.Parser(events, true);
		parser.accept(new JSONObject().put("type", "system").put("subtype", "init").put("mcp_servers",
				new JSONArray().put(new JSONObject().put("name", "graph").put("status", "connected"))));
		parser.accept(streamEvent(new JSONObject().put("type", "message_start")));
		parser.accept(streamEvent(new JSONObject().put("type", "content_block_delta").put("delta",
				new JSONObject().put("type", "thinking_delta").put("thinking", "hmm"))));
		parser.accept(streamEvent(new JSONObject().put("type", "content_block_start").put("content_block",
				new JSONObject().put("type", "text"))));
		parser.accept(streamEvent(new JSONObject().put("type", "content_block_delta").put("delta",
				new JSONObject().put("type", "text_delta").put("text", "Hi"))));
		parser.accept(streamEvent(new JSONObject().put("type", "content_block_start").put("content_block",
				new JSONObject().put("type", "text"))));
		parser.accept(new JSONObject().put("type", "result").put("result", "Hi"));
		check(text.equals(List.of("Hi", "\n\n")), "text deltas, with breaks between text blocks: " + text);
		check(thinking.equals(List.of("hmm")), "thinking deltas");
		check("Hi".equals(parser.finalText) && parser.error == null, "final result");

		ClaudeCodeAgentProvider.Parser failed = new ClaudeCodeAgentProvider.Parser(events, true);
		failed.accept(new JSONObject().put("type", "system").put("subtype", "init").put("mcp_servers",
				new JSONArray().put(new JSONObject().put("name", "graph").put("status", "failed"))));
		check(failed.error != null && failed.error.contains("failed"), "MCP connection failures are reported");
	}

	private static void parsesCodexStream() {
		List<String> text = new ArrayList<>();
		AgentEvents events = new RecordingEvents(new ArrayList<>(), null) {
			@Override
			public void onText(String delta) {
				text.add(delta);
			}
		};
		CodexAgentProvider.Parser parser = new CodexAgentProvider.Parser(events);
		JSONObject first = new JSONObject().put("type", "item.completed").put("item",
				new JSONObject().put("type", "agent_message").put("text", "One"));
		parser.accept(first);
		parser.accept(new JSONObject().put("type", "item.started").put("item",
				new JSONObject().put("type", "agent_message").put("text", "ignored")));
		parser.accept(new JSONObject().put("type", "item.completed").put("item",
				new JSONObject().put("type", "agent_message").put("text", "Two")));
		parser.accept(new JSONObject().put("type", "turn.failed").put("error", new JSONObject().put("message", "x")));
		check(text.equals(List.of("One", "\n\nTwo")), "completed messages only: " + text);
		check(parser.error != null && parser.error.contains("x"), "turn failures");
	}

	private static void runsOllamaToolLoop() throws Exception {
		List<JSONObject> requests = new CopyOnWriteArrayList<>();
		HttpServer fake = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		fake.createContext("/api/chat", exchange -> {
			try (exchange; InputStream in = exchange.getRequestBody()) {
				JSONObject body = new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
				requests.add(body);
				String lines;
				if (requests.size() == 1) {
					lines = new JSONObject().put("message", new JSONObject().put("role", "assistant")
							.put("content", "Let me check. ").put("tool_calls", new JSONArray().put(new JSONObject()
									.put("function", new JSONObject().put("name", "weather")
											.put("arguments", new JSONObject().put("city", "Oslo"))))))
							.put("done", false) + "\n" + new JSONObject().put("done", true) + "\n";
				} else {
					lines = new JSONObject().put("message", new JSONObject().put("role", "assistant")
							.put("thinking", "ok").put("content", "It is sunny.")).put("done", false) + "\n"
							+ new JSONObject().put("done", true) + "\n";
				}
				byte[] bytes = lines.getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(200, bytes.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(bytes);
				}
			}
		});
		fake.start();
		try {
			String url = "http://127.0.0.1:" + fake.getAddress().getPort();
			LoomSettings.updateAndApply(settings -> settings.put("llm_server_url", url));
			List<String> calls = new CopyOnWriteArrayList<>();
			StringBuilder text = new StringBuilder();
			StringBuilder thinking = new StringBuilder();
			AgentEvents events = new RecordingEvents(calls, AgentToolResult.text("Sunny, 21C")) {
				@Override
				public void onText(String delta) {
					text.append(delta);
				}

				@Override
				public void onReasoning(String delta) {
					thinking.append(delta);
				}
			};
			JSONObject user = new JSONObject().put("role", "user").put("content", "Weather in Oslo?");
			AgentRequest request = new AgentRequest("test-model", "Be brief.", new JSONArray(), user,
					AgentTool.parseAll("[{\"name\":\"weather\",\"parameters\":{\"type\":\"object\"}}]"), null);
			new OllamaAgentProvider().run(request, events);

			check(calls.equals(List.of("weather {\"city\":\"Oslo\"}")), "Ollama tool call executed: " + calls);
			check(text.toString().equals("Let me check. It is sunny."), "streamed text: " + text);
			check(thinking.toString().equals("ok"), "streamed thinking");
			check(requests.size() == 2, "a second request carries the tool result");
			JSONObject first = requests.get(0);
			check(first.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name")
					.equals("weather") && first.getBoolean("stream"), "tools and streaming are requested");
			check(first.getJSONArray("messages").getJSONObject(0).getString("role").equals("system"), "system prompt");
			JSONArray second = requests.get(1).getJSONArray("messages");
			JSONObject toolMessage = second.getJSONObject(second.length() - 1);
			check("tool".equals(toolMessage.getString("role")) && toolMessage.getString("content").equals("Sunny, 21C")
					&& toolMessage.getString("tool_name").equals("weather"), "tool result message: " + toolMessage);
			check(second.getJSONObject(second.length() - 2).has("tool_calls"), "assistant tool_calls are echoed");
		} finally {
			fake.stop(0);
		}
	}

	private static JSONObject streamEvent(JSONObject event) {
		return new JSONObject().put("type", "stream_event").put("event", event);
	}

	private static JSONObject rpc(HttpClient http, AgentToolServer server, String token, String origin, String method,
			JSONObject params) throws IOException, InterruptedException {
		String body = new JSONObject().put("jsonrpc", "2.0").put("id", 7).put("method", method).put("params", params)
				.toString();
		HttpResponse<String> response = post(http, server, token, origin, body);
		check(response.statusCode() == 200, method + " returned " + response.statusCode());
		return new JSONObject(response.body());
	}

	private static HttpResponse<String> post(HttpClient http, AgentToolServer server, String token, String origin,
			String body) throws IOException, InterruptedException {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.endpoint()))
				.header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body));
		if (origin != null) {
			request.header("Origin", origin);
		}
		return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static void expectFailure(Runnable action, String messagePart) {
		try {
			action.run();
		} catch (IllegalArgumentException e) {
			check(e.getMessage().contains(messagePart), "unexpected message: " + e.getMessage());
			return;
		}
		throw new AssertionError("expected a failure mentioning " + messagePart);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	private static class RecordingEvents implements AgentEvents {
		private final List<String> calls;
		private final AgentToolResult result;

		RecordingEvents(List<String> calls, AgentToolResult result) {
			this.calls = calls;
			this.result = result;
		}

		@Override
		public void onText(String delta) {
		}

		@Override
		public void onReasoning(String delta) {
		}

		@Override
		public AgentToolResult callTool(String name, JSONObject arguments) {
			calls.add(name + " " + arguments);
			return result;
		}

		@Override
		public boolean isCancelled() {
			return false;
		}
	}
}
