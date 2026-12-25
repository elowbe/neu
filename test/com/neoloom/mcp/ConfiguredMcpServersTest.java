package com.neoloom.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.LoomSettings;
import com.neoloom.mcp.McpServerConfig.Blender;
import com.neoloom.mcp.McpServerConfig.Http;
import com.neoloom.mcp.McpServerConfig.Stdio;
import com.sun.net.httpserver.HttpServer;

class ConfiguredMcpServersTest {
	private static final Duration TIMEOUT = Duration.ofSeconds(5);
	private static final McpServerConfig OFF = new McpServerConfig("blender", false, new Blender("", ""));

	@TempDir Path root;

	@BeforeEach void init() {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("ConfiguredMcpServersTest");
	}

	private static void save(McpServerConfig... configs) {
		JSONArray servers = new JSONArray();
		for (var config : configs) servers.put(config.toJson());
		LoomSettings.edit(json -> json.put(McpServerConfig.SETTINGS_KEY, servers));
	}

	@Test void profilesValidateAndRoundTrip() {
		var profiles = List.of(OFF,
				new McpServerConfig("docs", true, new Http("https://example.com", Map.of("X-Api-Key", "${KEY}"))),
				new McpServerConfig("tools", false, new Stdio("test", List.of("one two"), "", Map.of("K", "V"))));
		save(profiles.toArray(McpServerConfig[]::new));
		assertEquals(profiles, McpServerConfig.load(message -> fail(message)));
		List<String> warnings = new ArrayList<>();
		var partial = McpServerConfig.fromJson(new JSONArray().put(OFF.toJson()).put(OFF.toJson())
				.put(new JSONObject().put("type", "broken")).put(profiles.get(1).toJson()), warnings::add);
		assertEquals(profiles.subList(0, 2), partial);
		assertEquals(2, warnings.size());
		assertThrows(IllegalArgumentException.class, () -> new Http("file:///tmp/test", Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new Http("https://example.com", Map.of("Host", "bad")));
		assertThrows(IllegalArgumentException.class, () -> new McpServerConfig("Blender", true, profiles.get(1).connection()));
		assertThrows(IllegalArgumentException.class, () -> new Blender("localhost", "65536"));
		assertThrows(IllegalArgumentException.class, () -> McpServerConfig.arguments(new JSONArray("[3]")));
	}

	@Test void blenderDefaultsAndDisableAcrossOverlappingTabs() throws Exception {
		var service = new NeuMcpAgentService(null, () -> "");
		try (ServerSocket socket = new ServerSocket(0)) {
			Thread.startVirtualThread(() -> BlenderMcpToolsTest.serve(socket, new ArrayList<>()));
			Files.writeString(root.resolve("env"), "BLENDER_MCP_HOST=127.0.0.1\nBLENDER_MCP_PORT=" + socket.getLocalPort());
			assertEquals(List.of(new McpServerConfig("blender", true, new Blender("", ""))),
					McpServerConfig.load(message -> fail(message)));
			service.newSession(null).run((request, events) -> {
				try (var client = new McpClient(request.endpoint(), request.token())) {
					assertTrue(request.systemPrompt().contains("blender_export it as .glb"));
					assertEquals(4, client.listTools().stream().filter(t -> t.name().startsWith("blender_")).count());
					save(OFF);
					service.newSession(null).run((other, ignored) -> {
						try (var next = new McpClient(other.endpoint(), other.token())) {
							assertFalse(other.systemPrompt().contains("blender_"));
							assertTrue(next.listTools().stream().noneMatch(t -> t.name().startsWith("blender_")));
							assertThrows(McpClient.McpException.class,
									() -> next.callTool("blender_python", new JSONObject(), TIMEOUT));
						}
						return "ok";
					}, "test:fake", null, null, null, "second", null);
					assertTrue(client.callTool("blender_python", new JSONObject().put("code", "result = {}"), TIMEOUT)
							.text().contains("hello from fake"));
				}
				return "ok";
			}, "test:fake", null, null, null, "first", null);
			try (var test = new McpConnections()) {
				assertTrue(test.test(new McpServerConfig("blender", false,
						new Blender("127.0.0.1", "" + socket.getLocalPort()))).contains("5.2-fake"));
			}
		} finally {
			service.shutdown();
		}
	}

	@Test void httpSessionDiscoveryAndCallThroughAgentEndpoint() throws Exception {
		Files.writeString(root.resolve("env"), "NEU_TEST_SECRET=local-only\n");
		var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var deleted = new CountDownLatch(1);
		var failure = new AtomicReference<Throwable>();
		http.createContext("/mcp", exchange -> {
			try (exchange) {
				assertEquals("Bearer local-only", exchange.getRequestHeaders().getFirst("Authorization"));
				if (exchange.getRequestMethod().equals("DELETE")) {
					assertEquals("s1", exchange.getRequestHeaders().getFirst("Mcp-Session-Id"));
					exchange.sendResponseHeaders(204, -1);
					deleted.countDown();
					return;
				}
				JSONObject request = new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				String method = request.getString("method");
				JSONObject result = new JSONObject();
				if ("initialize".equals(method)) {
					exchange.getResponseHeaders().add("Mcp-Session-Id", "s1");
					result.put("protocolVersion", "2025-06-18").put("capabilities", new JSONObject());
				} else {
					assertEquals("s1", exchange.getRequestHeaders().getFirst("Mcp-Session-Id"));
					assertEquals("2025-06-18", exchange.getRequestHeaders().getFirst("MCP-Protocol-Version"));
					if ("notifications/initialized".equals(method)) {
						exchange.sendResponseHeaders(202, -1);
						return;
					}
					JSONObject params = request.getJSONObject("params");
					if ("tools/list".equals(method)) {
						boolean first = !params.has("cursor");
						if (first) result.put("nextCursor", "page2");
						else assertEquals("page2", params.getString("cursor"));
						result.put("tools", new JSONArray().put(tool(first ? "find.it" : "find_it")));
					} else {
						assertEquals("tools/call", method);
						assertEquals("hi", params.getJSONObject("arguments").getString("text"));
						result.put("isError", "find_it".equals(params.getString("name")))
								.put("structuredContent", new JSONObject().put("count", 2))
								.put("content", new JSONArray().put(new JSONObject().put("type", "image")
										.put("data", "YWJj").put("mimeType", "image/jpeg"))
										.put(new JSONObject().put("type", "text").put("text", params.getString("name"))));
					}
				}
				JSONObject reply = new JSONObject().put("jsonrpc", "2.0").put("id", request.get("id")).put("result", result);
				boolean sse = method.equals("tools/call");
				exchange.getResponseHeaders().add("Content-Type", sse ? "text/event-stream" : "application/json");
				byte[] bytes = (sse ? "data: {\"method\":\"notifications/progress\"}\n\ndata: " + reply + "\n\n"
						: reply.toString()).getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
			} catch (Throwable e) {
				failure.set(e);
			}
		});
		http.start();
		var service = new NeuMcpAgentService(null, () -> "");
		try {
			String url = "http://127.0.0.1:" + http.getAddress().getPort() + "/mcp";
			var docs = new McpServerConfig("docs", true, new Http(url, Map.of("Authorization", "Bearer ${NEU_TEST_SECRET}")));
			save(OFF, docs, new McpServerConfig("disabled", false, docs.connection()),
					new McpServerConfig("broken", true, new Stdio("does-not-exist-neu-test", List.of(), "", Map.of())));
			List<String> warnings = new ArrayList<>();
			service.newSession(null).run((request, events) -> {
				assertTrue(request.systemPrompt().contains("docs__"));
				assertFalse(request.systemPrompt().contains("local-only"));
				try (var client = new McpClient(request.endpoint(), request.token())) {
					var names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
					assertTrue(names.containsAll(List.of("get_graph", "docs__find_it", "docs__find_it_2")));
					assertFalse(names.stream().anyMatch(n -> n.startsWith("disabled__")));
					var args = new JSONObject().put("text", "hi");
					var result = client.callRaw("docs__find_it", args, TIMEOUT);
					assertEquals("image/jpeg", result.getJSONArray("content").getJSONObject(0).getString("mimeType"));
					assertEquals("find.it", result.getJSONArray("content").getJSONObject(1).getString("text"));
					assertEquals(2, result.getJSONObject("structuredContent").getInt("count"));
					assertFalse(result.getBoolean("isError"));
					assertTrue(client.callTool("docs__find_it_2", args, TIMEOUT).isError());
				}
				return "ok";
			}, "test:fake", null, null, null, "first", new McpAgent.Listener() {
				public void onText(String text) {}
				public void onToolCall(String tool, String args) {}
				public void onToolResult(String tool, boolean error, String text) {}
				public void onStatus(String status) { warnings.add(status); }
			});
			assertEquals(1, warnings.size());
			assertTrue(warnings.getFirst().contains("broken"));
			assertTrue(deleted.await(5, TimeUnit.SECONDS));
		} finally {
			service.shutdown();
			http.stop(0);
			if (failure.get() != null) throw new AssertionError(failure.get());
		}
	}

	private static JSONObject tool(String name) {
		return new JSONObject().put("name", name).put("description", "Echo text")
				.put("inputSchema", new JSONObject("{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}"));
	}

	private McpServerConfig child(String mode) throws Exception {
		String classes = Path.of(ConfiguredMcpServersTest.class.getProtectionDomain().getCodeSource().getLocation().toURI())
				+ File.pathSeparator + Path.of(JSONObject.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		return new McpServerConfig("local", true, new Stdio(ProcessHandle.current().info().command().orElseThrow(),
				List.of("-cp", classes, StdioFixture.class.getName(), mode, "two words"), root.toString(), Map.of("CHECK", "ok")));
	}

	/** Runs in a separate JVM, only using the JSON library on its class path. */
	public static class StdioFixture {
		public static void main(String[] args) throws Exception {
			Files.writeString(Path.of("pid"), "" + ProcessHandle.current().pid());
			var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, StandardCharsets.UTF_8));
			for (String line; (line = in.readLine()) != null;) {
				JSONObject request = new JSONObject(line);
				if (args[0].equals("hang")) Thread.sleep(60_000);
				if (!request.has("id")) continue;
				JSONObject result = new JSONObject();
				switch (request.getString("method")) {
				case "initialize" -> result.put("protocolVersion", "2025-11-25");
				case "tools/list" -> result.put("tools", new JSONArray().put(new JSONObject().put("name", "echo")));
				case "tools/call" -> result.put("content", new JSONArray().put(new JSONObject().put("type", "text")
						.put("text", System.getenv("CHECK") + " " + args[1] + " " + request.getJSONObject("params")
								.getJSONObject("arguments").getString("text"))));
				default -> throw new IllegalStateException();
				}
				System.out.println(new JSONObject().put("jsonrpc", "2.0").put("id", request.get("id")).put("result", result));
			}
		}
	}

	@Test void stdioRunsAndExits() throws Exception {
		save(OFF, child("echo"));
		var service = new NeuMcpAgentService(null, () -> "");
		try {
			service.newSession(null).run((request, events) -> {
				try (var client = new McpClient(request.endpoint(), request.token())) {
					var result = client.callTool("local__echo", new JSONObject().put("text", "hi"), TIMEOUT);
					assertEquals("ok two words hi", result.text());
				}
				return "ok";
			}, "test:fake", null, null, null, "first", null);
			assertExited();
		} finally {
			service.shutdown();
		}
	}

	@Test void stopDuringDiscoveryClosesChild() throws Exception {
		save(OFF, child("hang"));
		var service = new NeuMcpAgentService(null, () -> "");
		try {
			var session = service.newSession(null);
			var run = new FutureTask<>(() -> assertThrows(McpAgent.StoppedException.class, () ->
					session.run((request, events) -> fail("Stopped before provider"), "test:fake", null, null, null, "", null)));
			Thread.startVirtualThread(run);
			for (int i = 0; i < 250 && !Files.exists(root.resolve("pid")); i++) Thread.sleep(20);
			assertTrue(Files.exists(root.resolve("pid")));
			session.stop();
			run.get(5, TimeUnit.SECONDS);
			assertExited();
		} finally {
			service.shutdown();
		}
	}

	private void assertExited() throws Exception {
		long pid = Long.parseLong(Files.readString(root.resolve("pid")));
		var child = ProcessHandle.of(pid);
		if (child.isPresent()) child.get().onExit().get(5, TimeUnit.SECONDS);
		assertFalse(ProcessHandle.of(pid).isPresent());
	}
}
