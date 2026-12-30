package com.neoloom.mcp;

import static com.neoloom.mcp.OllamaMcpAgentTest.done;
import static com.neoloom.mcp.OllamaMcpAgentTest.toolCallChunk;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.LoomSettings;
import com.neoloom.mcp.NeuMcpAgentService.SubagentModel;
import com.neoloom.mcp.OllamaMcpAgentTest.FakeOllama;
import com.neoloom.mcp.OllamaMcpAgentTest.Reply;

class SubagentsTest {
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	private static final class Parent extends OllamaMcpAgentTest.RecordingListener {
		final AgentTodos todos = new AgentTodos();
		final ConcurrentHashMap<Integer, Log> logs = new ConcurrentHashMap<>();
		final ConcurrentHashMap<Integer, Map<String, List<String>>> grants = new ConcurrentHashMap<>();

		@Override public AgentTodos todos() { return todos; }

		@Override public Log onSubagent(int id, String model, String task, Map<String, List<String>> access, Runnable stop) {
			Log log = new Log(model, task, stop);
			logs.put(id, log);
			grants.put(id, access);
			return log;
		}
	}

	private static final class Log extends OllamaMcpAgentTest.RecordingListener implements McpAgent.SubagentListener {
		final String model, task;
		final Runnable stop;
		final CountDownLatch ended = new CountDownLatch(1);
		String answer;
		Throwable failure;

		Log(String model, String task, Runnable stop) {
			this.model = model;
			this.task = task;
			this.stop = stop;
		}

		@Override public void onEnd(String answer, Throwable failure) {
			this.answer = answer;
			this.failure = failure;
			ended.countDown();
		}
	}

	@BeforeEach void init(@TempDir Path root) {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("SubagentsTest");
		var off = new McpServerConfig("blender", false, new McpServerConfig.Blender("", ""));
		LoomSettings.edit(settings -> settings.put(McpServerConfig.SETTINGS_KEY, new JSONArray().put(off.toJson())));
	}

	@Test void delegatesToChosenModelWithSharedToolsAndAnIndependentConversation() throws Exception {
		var ollama = new FakeOllama();
		var service = new NeuMcpAgentService(null, ollama::url);
		var listener = new Parent();
		try {
			String custom = "Prefer existing modules.";
			LoomSettings.edit(settings -> settings.put(com.neoloom.main.AgentGuidance.CUSTOM_INSTRUCTIONS, custom));
			ollama.capabilities.put("thinking");
			ollama.replies.add(Reply.stream(toolCallChunk("list_tool_outputs", new JSONObject()), done("")));
			ollama.replies.add(Reply.stream(done("Checked outputs.")));
			McpAgent parent = (request, events) -> {
				assertTrue(request.systemPrompt().contains("spawn_subagent"));
				assertTrue(request.systemPrompt().endsWith(custom));
				try (var client = new McpClient(request.endpoint(), request.token())) {
					assertTrue(client.callTool("spawn_subagent", new JSONObject().put("task", " "), TIMEOUT).isError());
					assertTrue(client.callTool("wait_subagent", new JSONObject().put("id", 99), TIMEOUT).isError());
					var task = new JSONObject().put("task", "Check the outputs.").put("model", "other");
					var start = client.callTool("spawn_subagent", task, TIMEOUT);
					assertFalse(start.isError(), start.text());
					assertTrue(start.text().contains("ollama:helper:latest"));
					var answer = client.callTool("wait_subagent", new JSONObject().put("id", 1), TIMEOUT);
					assertFalse(answer.isError(), answer.text());
					assertTrue(answer.text().contains("Checked outputs."), answer.text());
					assertEquals(0, listener.logs.get(1).ended.getCount(), "wait returns after the log closes");
					return "done";
				}
			};
			service.newSession(null).run(parent, "openai:gpt-6.3-astra", "high", null, null,
					"parent private history", List.of(), listener, new SubagentModel("ollama:helper:latest", "off"));
			assertEquals(2, ollama.chatRequests.size());
			var child = ollama.chatRequests.getFirst();
			assertEquals("helper:latest", child.getString("model"));
			assertFalse(child.getBoolean("think"));
			String tools = child.getJSONArray("tools").toString();
			assertTrue(tools.contains("comfyui_run"));
			assertFalse(tools.contains("spawn_subagent"));
			assertFalse(tools.contains("wait_subagent"));
			assertFalse(tools.contains("update_todos"));
			String messages = child.getJSONArray("messages").toString();
			assertTrue(messages.contains("Check the outputs."));
			assertTrue(messages.contains(custom));
			assertFalse(messages.contains("parent private history"));
			assertTrue(listener.text.isEmpty());
			assertTrue(listener.calls.isEmpty());
			Log log = listener.logs.get(1);
			assertTrue(log.ended.await(5, TimeUnit.SECONDS));
			assertEquals("ollama:helper:latest", log.model);
			assertEquals("Check the outputs.", log.task);
			assertTrue(log.calls.getFirst().startsWith("list_tool_outputs"));
			assertTrue(log.results.getFirst().startsWith("OK list_tool_outputs"));
			assertTrue(log.text.toString().contains("Checked outputs."));
			assertEquals("Checked outputs.", log.answer);
			assertNull(log.failure);
		} finally {
			service.shutdown();
			ollama.stop();
		}
	}

	@Test void followUpsCanDelegateAgainAndOffRemovesToolsAndReminders() throws Exception {
		var ollama = new FakeOllama();
		var service = new NeuMcpAgentService(null, ollama::url);
		var session = service.newSession(null);
		var history = new JSONArray();
		var choice = new SubagentModel("ollama:helper", null);
		var delegation = List.of("list_subagent_tools", "spawn_subagent", "wait_subagent");
		try {
			for (boolean enabled : List.of(true, true, false, true)) {
				var listener = new Parent();
				session.run((request, events) -> {
					assertEquals(enabled, request.systemPrompt().contains("spawn_subagent"));
					if (!history.isEmpty()) {
						int reminder = request.prompt().indexOf("spawn_subagent");
						assertEquals(enabled, reminder >= 0);
						if (enabled) {
							assertTrue(reminder > request.prompt().lastIndexOf("=== End of conversation ==="));
							assertTrue(reminder < request.prompt().indexOf("User request:"));
						}
					}
					try (var client = new McpClient(request.endpoint(), request.token())) {
						var names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
						assertTrue(names.contains("get_graph"));
						for (String name : delegation) {
							assertEquals(enabled, names.contains(name));
							if (!enabled) assertThrows(McpClient.McpException.class,
									() -> client.callTool(name, new JSONObject().put("task", "Review").put("id", 1), TIMEOUT));
						}
						var plan = new JSONObject().put("items", List.of("Inspect", "Check outputs")).put("completed", 0);
						assertFalse(client.callTool(AgentTodos.TOOL, plan, TIMEOUT).isError());
						var progress = client.callTool(AgentTodos.TOOL, new JSONObject().put("completed", 1), TIMEOUT);
						assertEquals(enabled, progress.text().contains("spawn_subagent"));
						if (enabled) {
							var wait = new JSONObject().put("id", 1);
							assertTrue(client.callTool("wait_subagent", wait, TIMEOUT).isError());
							var task = new JSONObject().put("task", "Check outputs");
							assertFalse(client.callTool("spawn_subagent", task, TIMEOUT).isError());
							assertFalse(client.callTool("wait_subagent", wait, TIMEOUT).isError());
						}
						var done = client.callTool(AgentTodos.TOOL, new JSONObject().put("completed", 2), TIMEOUT);
						assertFalse(done.text().contains("spawn_subagent"));
					}
					return "Checked";
				}, "ollama:parent", null, null, history, "Check again", List.of(), listener, enabled ? choice : null);
				assertEquals(enabled ? 1 : 0, listener.logs.size());
				history.put(new JSONObject().put("role", "user").put("content", "Check again"))
						.put(new JSONObject().put("role", "assistant").put("content", "Checked"));
			}
			assertEquals(3, ollama.chatRequests.size());
		} finally {
			service.shutdown();
			ollama.stop();
		}
	}

	@Test void parentCanCombineServerAndToolGrantsAndStartToolFreeChildren(@TempDir Path root) throws Exception {
		var ollama = new FakeOllama();
		var service = new NeuMcpAgentService(null, ollama::url);
		var upstream = new McpServer("docs", "Docs", "1", null);
		upstream.addTool(new McpServer.Tool("lookup", "Lookup", "Find docs", NeuMcpTools.schema(new JSONObject()),
				null, (args, ctx) -> McpServer.ToolResult.ok("found")));
		upstream.start(0);
		var listener = new Parent();
		try (var socket = new java.net.ServerSocket(0)) {
			Thread.startVirtualThread(() -> BlenderMcpToolsTest.serve(socket, new java.util.ArrayList<>()));
			var docs = new McpServerConfig("docs", true, new McpServerConfig.Http(upstream.endpoint(),
					Map.of("Authorization", "Bearer " + upstream.issueToken())));
			var blender = new McpServerConfig("blender", true, new McpServerConfig.Blender("127.0.0.1", "" + socket.getLocalPort()));
			Path graph = Files.writeString(root.resolve("analyze.neu"), "{\"nodes\":[]}");
			// A custom tool with a built-in prefix still belongs to Neu.
			var custom = new CustomAgentTool(null, "comfyui_analyze", graph.toString(), "Analyze results", true);
			LoomSettings.edit(settings -> settings.put(McpServerConfig.SETTINGS_KEY,
					new JSONArray().put(docs.toJson()).put(blender.toJson()))
					.put(CustomAgentTool.SETTINGS_KEY, CustomAgentTool.toJson(List.of(custom))));
			service.newSession(null).run((request, events) -> {
				assertTrue(request.systemPrompt().contains("allow_tools"));
				try (var client = new McpClient(request.endpoint(), request.token())) {
					JSONObject catalog = new JSONObject(client.callTool("list_subagent_tools", new JSONObject(), TIMEOUT).text());
					assertTrue(catalog.getJSONArray("neu").toList().containsAll(List.of("get_graph", "comfyui_analyze")));
					assertFalse(catalog.toString().contains("spawn_subagent"));
					assertFalse(catalog.toString().contains("list_subagent_tools"));
					assertTrue(catalog.getJSONArray("comfyui").toList().contains("comfyui_run"));
					assertTrue(catalog.getJSONArray("blender").toList().contains("blender_python"));
					assertEquals(List.of("docs__lookup"), catalog.getJSONArray("docs").toList());
					for (JSONObject invalid : List.of(new JSONObject().put("allowed_tools", new JSONArray()),
							new JSONObject().put("allow_servers", List.of("missing")),
							new JSONObject().put("allow_tools", List.of("spawn_subagent")),
							new JSONObject().put("deny_tools", List.of(15)),
							new JSONObject().put("allow_tools", JSONObject.NULL))) {
						assertTrue(client.callTool("spawn_subagent", invalid.put("task", "test"), TIMEOUT).isError());
					}
					assertTrue(listener.logs.isEmpty());
					List<JSONObject> grants = List.of(
							new JSONObject().put("allow_servers", List.of("neu", "comfyui", "docs"))
									.put("deny_servers", List.of("neu"))
									.put("allow_tools", List.of("get_graph", "comfyui_nodes", "comfyui_run", "blender_view", "docs__lookup"))
									.put("deny_tools", List.of("comfyui_run")),
							new JSONObject().put("allow_tools", List.of("get_graph")),
							new JSONObject().put("allow_tools", new JSONArray()),
							new JSONObject().put("allow_servers", List.of("comfyui")));
					for (int i = 0; i < grants.size(); i++) {
						var start = client.callTool("spawn_subagent", grants.get(i).put("task", "Review"), TIMEOUT);
						assertFalse(start.isError(), start.text());
						var answer = client.callTool("wait_subagent", new JSONObject().put("id", i + 1), TIMEOUT);
						assertFalse(answer.isError(), answer.text());
					}
					assertTrue(client.listTools().stream().anyMatch(t -> "get_graph".equals(t.name())));
					assertEquals("found", client.callTool("docs__lookup", new JSONObject(), TIMEOUT).text());
				}
				return "done";
			}, "ollama:helper", null, null, null, "", listener);
			assertEquals(Map.of("docs", List.of("docs__lookup"), "comfyui", List.of("comfyui_nodes")), listener.grants.get(1));
			assertEquals(Map.of("neu", List.of("get_graph")), listener.grants.get(2));
			assertTrue(listener.grants.get(3).isEmpty());
			assertEquals(List.of("comfyui"), List.copyOf(listener.grants.get(4).keySet()));
			assertTrue(listener.grants.get(4).get("comfyui").contains("comfyui_run"));
			assertFalse(listener.grants.get(4).get("comfyui").contains("comfyui_analyze"));
			assertEquals(4, ollama.chatRequests.size());
			for (int i = 0; i < 4; i++) {
				var body = ollama.chatRequests.get(i);
				var tools = body.optJSONArray("tools", new JSONArray());
				var names = new java.util.ArrayList<String>();
				for (int j = 0; j < tools.length(); j++)
					names.add(tools.getJSONObject(j).getJSONObject("function").getString("name"));
				assertEquals(listener.grants.get(i + 1).values().stream().flatMap(List::stream).sorted().toList(),
						names.stream().sorted().toList());
				String system = body.getJSONArray("messages").getJSONObject(0).getString("content");
				assertEquals(i == 3, system.contains("ComfyUI workflows"));
				assertFalse(system.contains("blender_python"));
				assertFalse(system.contains("comfyui_analyze"));
			}
		} finally {
			service.shutdown();
			ollama.stop();
			upstream.stop();
		}
	}

	@Test void scopedTokensEnforceDirectCallsEvenForGlobalTools() throws Exception {
		var server = new McpServer("neu", "Neu", "1", "global guidance");
		var tool = new McpServer.Tool("get_graph", "Graph", "Read graph", NeuMcpTools.schema(new JSONObject()),
				null, (args, ctx) -> McpServer.ToolResult.ok("ok"));
		server.addTool(tool);
		server.start(0);
		String full = server.issueToken(), restricted = server.issueScopedToken(Map.of(tool.name(), tool));
		String empty = server.issueScopedToken(Map.of());
		try (var parent = new McpClient(server.endpoint(), full);
				var child = new McpClient(server.endpoint(), restricted);
				var none = new McpClient(server.endpoint(), empty)) {
			server.setRunTools(empty, Map.of(tool.name(), tool)); // Cannot turn a child into an unrestricted run.
			server.addTool(new McpServer.Tool("new_tool", "New", "Added later", tool.inputSchema(), null, tool.handler()));
			assertTrue(none.listTools().isEmpty());
			assertThrows(McpClient.McpException.class, () -> none.callTool("get_graph", new JSONObject(), TIMEOUT));
			assertThrows(McpClient.McpException.class, () -> child.callTool("new_tool", new JSONObject(), TIMEOUT));
			assertEquals("ok", child.callTool("get_graph", new JSONObject(), TIMEOUT).text());
			assertEquals("ok", parent.callTool("new_tool", new JSONObject(), TIMEOUT).text());
		} finally {
			server.stop();
		}
	}

	@Test void parallelJobsBelongToOneTurnAndStopWithIt() throws Exception {
		for (boolean explicitStop : List.of(true, false)) {
			var started = new Semaphore(0);
			var stopped = new CountDownLatch(5);
			var service = new NeuMcpAgentService(null, () -> {
				started.release();
				try {
					new CountDownLatch(1).await(15, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					stopped.countDown();
				}
				throw new IllegalStateException("Stopped before connecting");
			});
			var session = service.newSession(null);
			var listener = new Parent();
			try {
				session.run((request, events) -> {
					try (var client = new McpClient(request.endpoint(), request.token())) {
						var task = new JSONObject().put("task", "Review");
						for (int i = 0; i < 4; i++)
							assertFalse(client.callTool("spawn_subagent", task, TIMEOUT).isError());
						assertTrue(started.tryAcquire(4, 5, TimeUnit.SECONDS));
						assertTrue(client.callTool("spawn_subagent", task, TIMEOUT).isError());
						var plan = new JSONObject().put("items", List.of("Inspect", "Build", "Test")).put("completed", 0);
						assertFalse(client.callTool(AgentTodos.TOOL, plan, TIMEOUT).isError());
						var progress = new JSONObject().put("completed", 1);
						assertFalse(client.callTool(AgentTodos.TOOL, progress, TIMEOUT).text().contains("spawn_subagent"));
						var poll = new JSONObject().put("id", 1).put("wait_seconds", 0);
						assertTrue(client.callTool("wait_subagent", poll, TIMEOUT).text().contains("still running"));
						service.newSession(null).run((other, ignored) -> {
							try (var second = new McpClient(other.endpoint(), other.token())) {
								assertTrue(second.callTool("wait_subagent", poll, TIMEOUT).isError());
							}
							return "done";
						}, "ollama:helper", null, null, null, "", null);
						listener.logs.get(1).stop.run();
						assertTrue(client.callTool("wait_subagent", poll, TIMEOUT).text().contains("stopped"));
						assertTrue(client.callTool("wait_subagent", poll.put("id", 2), TIMEOUT).text().contains("still running"));
						progress.put("completed", 2);
						assertTrue(client.callTool(AgentTodos.TOOL, progress, TIMEOUT).text().contains("spawn_subagent"));
						assertFalse(client.callTool("spawn_subagent", task, TIMEOUT).isError());
						assertTrue(started.tryAcquire(5, TimeUnit.SECONDS));
						assertTrue(session.isRunning());
						if (explicitStop) {
							session.stop();
							assertTrue(stopped.await(5, TimeUnit.SECONDS));
						}
					}
					return "done";
				}, "ollama:helper", null, null, null, "", listener);
				assertEquals(5, listener.logs.size());
				for (Log log : listener.logs.values()) {
					assertTrue(log.ended.await(5, TimeUnit.SECONDS));
					assertInstanceOf(McpAgent.StoppedException.class, log.failure);
				}
				assertTrue(stopped.await(5, TimeUnit.SECONDS));
			} finally {
				service.shutdown();
			}
		}
	}

	@Test void inheritsParentAndReportsChildFailure() throws Exception {
		var ollama = new FakeOllama();
		var service = new NeuMcpAgentService(null, ollama::url);
		try {
			ollama.modelMissing = true;
			var listener = new Parent();
			service.newSession(null).run((request, events) -> {
				try (var client = new McpClient(request.endpoint(), request.token())) {
					var start = client.callTool("spawn_subagent", new JSONObject().put("task", "Review"), TIMEOUT);
					assertTrue(start.text().contains("ollama:ghost:latest"));
					var result = client.callTool("wait_subagent", new JSONObject().put("id", 1), TIMEOUT);
					assertTrue(result.isError());
					assertTrue(result.text().contains("ghost"), result.text());
				}
				return "done";
			}, "ollama:ghost:latest", null, null, null, "", listener);
			Log log = listener.logs.get(1);
			assertTrue(log.ended.await(5, TimeUnit.SECONDS));
			assertTrue(log.failure.getMessage().contains("ghost"));
		} finally {
			service.shutdown();
			ollama.stop();
		}
	}
}
