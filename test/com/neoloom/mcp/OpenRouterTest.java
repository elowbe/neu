package com.neoloom.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.agent.AgentEvents;
import com.loom.agent.AgentProvider;
import com.loom.agent.AgentProviderType;
import com.loom.agent.AgentRequest;
import com.loom.agent.AgentToolResult;
import com.loom.agent.OpenRouterAgentProvider;
import com.loom.agent.stats.AgentStats;
import com.loom.graph.Graph;
import com.loom.graph.nodes.OpenRouterChatNode;
import com.loom.graph.nodes.UiAgentChatNode;
import com.loom.openrouter.OpenRouterClient;
import com.sun.net.httpserver.HttpServer;

class OpenRouterTest {
	private final Queue<String> replies = new ConcurrentLinkedQueue<>();
	private final List<JSONObject> requests = new CopyOnWriteArrayList<>();
	private final List<String> authorization = new CopyOnWriteArrayList<>();
	private HttpServer server;
	private String baseUrl;

	@BeforeEach void start(@TempDir Path root) throws Exception {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("OpenRouterTest");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/api/v1/chat/completions", exchange -> {
			try (exchange) {
				authorization.add(exchange.getRequestHeaders().getFirst("Authorization"));
				requests.add(new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
				String reply = replies.remove();
				byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", reply.startsWith("{") ? "application/json" : "text/event-stream");
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
			}
		});
		server.start();
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
	}

	@AfterEach void stop() {
		server.stop(0);
	}

	private OpenRouterAgentProvider provider() {
		return new OpenRouterAgentProvider(new OpenRouterClient(baseUrl, "test-key"));
	}

	private static final String ANSWER = """
			: OPENROUTER PROCESSING

			data: {"choices":[{"delta":{"reasoning":"thinking"}}]}

			data: {"choices":[{"delta":{"content":"do"}}]}

			data: {"choices":[{"delta":{"content":"ne"},"finish_reason":"stop"}]}

			data: {"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":5,"cost":0.001}}

			data: [DONE]

			""";

	@Test void nodeSupportsHistoryImagesOptionsAndStreaming() {
		Graph graph = new Graph();
		var node = new OpenRouterChatNode(graph);
		assertEquals("https://openrouter.ai/api", node.getAttribute("serverUrl").getValue());
		node.setAttribute("serverUrl", baseUrl);
		node.setAttribute("apiKey", "test-key");
		node.setAttribute("system", "Be brief");
		node.setAttribute("chatlog", new JSONArray("[{role:'user',content:'previous'}]"));
		node.setAttribute("message", "Hello");
		node.setAttribute("image(s)", new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB));
		node.setAttribute("extraParams", new JSONObject().put("temperature", 0.25));
		replies.add("""
				{"choices":[{"message":{"role":"assistant","content":"hi"},"finish_reason":"stop"}],"usage":{"total_tokens":8}}
				""");
		node.execute();
		assertNull(node.getAttribute("error").getValue());
		assertEquals("hi", node.getAttribute("finalOutput").getValue());
		assertEquals("Bearer test-key", authorization.getFirst());
		JSONObject body = requests.getFirst();
		assertEquals("openrouter/auto", body.getString("model"));
		assertFalse(body.has("max_tokens"));
		assertEquals(0.25, body.getDouble("temperature"));
		assertFalse(body.getBoolean("stream"));
		JSONArray messages = body.getJSONArray("messages");
		assertEquals("Be brief", messages.getJSONObject(0).getString("content"));
		assertEquals("previous", messages.getJSONObject(1).getString("content"));
		assertTrue(messages.getJSONObject(2).getJSONArray("content").getJSONObject(1)
				.getJSONObject("image_url").getString("url").startsWith("data:image/png;base64,"));
		node.setAttribute("model", "vendor/model:free");
		node.setAttribute("stream", true);
		replies.add(ANSWER);
		node.execute();
		assertEquals("vendor/model:free", requests.getLast().getString("model"));
		assertEquals("done", node.getAttribute("streamOutput").getValue());
		assertEquals("thinking", node.getAttribute("finalReasoning").getValue());
		assertEquals("stop", node.getAttribute("finishReason").getValue());
		assertEquals(5, node.getAttributeValueAs("usage", JSONObject.class).getInt("completion_tokens"));
		assertEquals("done", node.getAttributeValueAs("newChatlog", JSONArray.class).getJSONObject(2).getString("content"));
	}

	@Test void agentRoutesOnlyAdvertisedToolsAndPreservesIdsAndReasoning() throws Exception {
		String model = "openrouter:vendor/model:free";
		assertInstanceOf(OpenRouterMcpAgent.class, new NeuMcpAgentService(null, null).agentFor(model));
		var mcp = new McpServer("neu", "Neu", "test", null);
		var image = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpeg", image);
		mcp.addTool(new McpServer.Tool("read", null, "Read a value", new JSONObject("{type:'object',properties:{n:{type:'integer'}}}"),
				null, (args, context) -> McpServer.ToolResult.image("value " + args.getInt("n"), image.toByteArray(), "image/jpeg")));
		mcp.start(0);
		try {
			String token = mcp.issueToken();
			replies.add("""
					data: {"choices":[{"delta":{"reasoning_details":[{"type":"reasoning.encrypted","data":"opaque"}],"tool_calls":[{"index":0,"id":"a","function":{"name":"read","arguments":"{"}},{"index":1,"id":"b","function":{"name":"read","arguments":"{"}}]}}]}
					data: {"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":"\\"n\\":2}"}},{"index":0,"function":{"arguments":"\\"n\\":1}"}}]},"finish_reason":"tool_calls"}]}
					data: [DONE]
					""");
			replies.add(ANSWER);
			var listener = new OllamaMcpAgentTest.RecordingListener();
			String answer = new OpenRouterMcpAgent(provider()).run(new McpAgent.Request(model, "low", "Instructions",
					"Read both", mcp.endpoint(), token, () -> false), listener);
			assertEquals("done", answer);
			assertEquals("done", listener.text.toString());
			assertEquals(2, listener.calls.size());
			assertEquals(List.of("Bearer test-key", "Bearer test-key"), authorization);
			JSONObject body = requests.getFirst();
			assertEquals("vendor/model:free", body.getString("model"));
			assertEquals("low", body.getJSONObject("reasoning").getString("effort"));
			assertEquals("read", body.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getString("name"));
			assertFalse(requests.toString().contains(token));
			JSONArray history = requests.getLast().getJSONArray("messages");
			assertEquals("opaque", history.getJSONObject(2).getJSONArray("reasoning_details").getJSONObject(0).getString("data"));
			assertEquals("a", history.getJSONObject(3).getString("tool_call_id"));
			assertEquals("value 1", history.getJSONObject(3).getString("content"));
			assertEquals("b", history.getJSONObject(4).getString("tool_call_id"));
			assertEquals("value 2", history.getJSONObject(4).getString("content"));
			assertTrue(history.getJSONObject(5).getJSONArray("content").getJSONObject(1)
					.getJSONObject("image_url").getString("url").startsWith("data:image/jpeg;base64,"));
			var usage = AgentStats.read(1).models().getFirst();
			assertEquals(model, usage.name());
			assertEquals(0.001, usage.cost());
		} finally {
			mcp.stop();
		}
	}

	@Test void embeddedAgentSupportsOpenRouterInExistingGraphs() throws Exception {
		var graph = new Graph();
		var node = new UiAgentChatNode(graph);
		node.getAttribute("provider").setOptions("ollama", "claude", "openai");
		assertTrue(Graph.fromJSON(graph.toJSON()).getNodeList().getFirst().getAttribute("provider").getOptions().contains("openrouter"));
		assertEquals(AgentProviderType.OPENROUTER, AgentProviderType.parse("OpenRouter:openai/gpt", null));
		assertInstanceOf(OpenRouterAgentProvider.class, AgentProviderType.OPENROUTER.create());
		replies.add(ANSWER);
		StringBuilder thoughts = new StringBuilder();
		var turn = new AgentRequest("", "System", new JSONArray("[{role:'assistant',content:'hello'}]"),
				new JSONObject("{role:'user',content:'hi'}"), List.of(), null);
		assertEquals("done", provider().run(turn, new AgentEvents() {
			@Override public void onText(String delta) {}
			@Override public void onReasoning(String delta) { thoughts.append(delta); }
			@Override public boolean isCancelled() { return false; }
			@Override public AgentToolResult callTool(String name, JSONObject arguments) { throw new AssertionError(); }
		}));
		assertEquals("thinking", thoughts.toString());
		assertFalse(requests.getFirst().has("reasoning"));
		assertEquals("hello", requests.getFirst().getJSONArray("messages").getJSONObject(1).getString("content"));
	}

	@Test void unavailableToolsAreNeverDispatched() {
		var turn = new AgentRequest("model", "", null, new JSONObject("{role:'user', content:'hi'}"), List.of(), null);
		replies.add("""
				data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"unknown","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}
				data: [DONE]
				""");
		IOException failure = assertThrows(IOException.class, () -> provider().run(turn, 1, s -> {}, s -> {}, () -> false,
				(id, name, args) -> { throw new AssertionError("Unavailable tool was dispatched"); }));
		assertTrue(failure.getMessage().contains("unavailable tool"));
		assertFalse(requests.getFirst().has("tools"));
	}

	@Test void stopCancelsAnAgentWaitingForResponseHeaders() throws Exception {
		CountDownLatch connected = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		server.createContext("/slow/v1/chat/completions", exchange -> {
			try (exchange) {
				connected.countDown();
				release.await(10, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		var agent = new OpenRouterAgentProvider(new OpenRouterClient(baseUrl.replace("/api", "/slow"), "key"));
		var turn = new AgentRequest("model", "", null, new JSONObject("{role:'user', content:'hi'}"), List.of(), null);
		try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
			var pending = pool.submit(() -> assertThrows(AgentProvider.CancelledException.class, () ->
					agent.run(turn, 1, s -> {}, s -> {}, () -> false, (id, name, args) -> { throw new AssertionError(); })));
			try {
				assertTrue(connected.await(3, TimeUnit.SECONDS));
				agent.cancel();
				pending.get(3, TimeUnit.SECONDS);
			} finally {
				release.countDown();
			}
		}
	}

	@Test void customServersNeverReceiveImplicitCredentialsAndStreamErrorsPropagate() {
		JSONObject body = new JSONObject().put("stream", true);
		assertThrows(IOException.class, () -> new OpenRouterClient(baseUrl, null).complete(body, s -> {}, s -> {}));
		assertTrue(requests.isEmpty());
		replies.add("data: {\"error\":{\"message\":\"no credits for test-key\"}}\n");
		var client = new OpenRouterClient(baseUrl, "test-key");
		IOException error = assertThrows(IOException.class, () -> client.complete(body, s -> {}, s -> {}));
		assertTrue(error.getMessage().contains("no credits"));
		assertFalse(error.getMessage().contains("test-key"));
		replies.add("data: {\"choices\":[{\"delta\":{\"content\":\"unfinished\"}}]}\n");
		assertThrows(IOException.class, () -> client.complete(body, s -> {}, s -> {}));
	}
}
