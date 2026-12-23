package com.neoloom.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import com.jinteractive.main.AppDirs;

final class AgentTodosTest {
	@Test
	void progressIsPublishedOnlyForTheCallingRun() throws Exception {
		AppDirs.init("AgentTodosTest");
		var service = new NeuMcpAgentService(null, () -> "");
		var session = service.newSession(null);
		var listener = new McpAgent.Listener() {
			final AgentTodos todos = new AgentTodos();
			public AgentTodos todos() { return todos; }
			public void onText(String delta) {}
			public void onToolCall(String tool, String args) {}
			public void onToolResult(String tool, boolean error, String result) {}
		};
		Duration timeout = Duration.ofSeconds(5);
		try {
			session.run((request, events) -> {
				var client = new McpClient(request.endpoint(), request.token());
				assertTrue(request.systemPrompt().contains(AgentTodos.TOOL));
				assertTrue(client.listTools().stream().anyMatch(t -> t.name().equals(AgentTodos.TOOL)));
				var args = new JSONObject().put("completed", 0);
				assertTrue(client.callTool(AgentTodos.TOOL, args, timeout).isError());
				assertNull(events.todos().snapshot());
				args.put("items", new JSONArray(List.of("Read graph", "Add node", "Test graph")));
				assertFalse(client.callTool(AgentTodos.TOOL, args, timeout).isError());
				assertEquals(0f, events.todos().snapshot().fraction());
				var advance = new JSONObject().put("completed", 1);
				assertFalse(client.callTool(AgentTodos.TOOL, advance, timeout).isError());
				var snapshot = events.todos().snapshot();
				assertEquals(1f / 3, snapshot.fraction());
				assertEquals("Add node", snapshot.items().get(snapshot.completed()));
				assertTrue(client.callTool(AgentTodos.TOOL, advance.put("completed", 4), timeout).isError());
				assertTrue(client.callTool(AgentTodos.TOOL, args.put("items", new JSONArray().put(" ")), timeout).isError());
				assertSame(snapshot, events.todos().snapshot());
				service.newSession(null).run((other, ignored) -> {
					var second = new McpClient(other.endpoint(), other.token());
					assertFalse(other.systemPrompt().contains(AgentTodos.TOOL));
					assertTrue(second.listTools().stream().noneMatch(t -> t.name().equals(AgentTodos.TOOL)));
					return "ok";
				}, "test:fake", null, null, null, "Another run", null);
				assertFalse(client.callTool(AgentTodos.TOOL, advance.put("completed", 3), timeout).isError());
				assertTrue(events.todos().snapshot().done());
				assertEquals(1f, events.todos().snapshot().fraction());
				return "done";
			}, "test:fake", null, null, null, "Build a graph", listener);
		} finally {
			service.shutdown();
		}
	}
}
