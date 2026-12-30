package com.neoloom.mcp;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.agent.AgentProvider;
import com.loom.agent.AgentRequest;
import com.loom.agent.AgentTool;
import com.loom.agent.OpenRouterAgentProvider;
import com.neoloom.main.AgentGuidance;

/** Only the tools exposed to this run's MCP token are offered to OpenRouter. */
final class OpenRouterMcpAgent implements McpAgent {
	private final OpenRouterAgentProvider provider;
	private volatile McpClient active;

	OpenRouterMcpAgent(OpenRouterAgentProvider provider) {
		this.provider = provider;
	}

	@Override
	public void cancel() {
		provider.cancel();
		McpClient client = active;
		if (client != null) client.close();
	}

	@Override
	public String run(Request request, Listener listener) throws Exception {
		String model = request.model().substring(request.model().indexOf(':') + 1).strip();
		if (model.isEmpty()) throw new IOException("Pick an OpenRouter model first.");
		try (McpClient mcp = new McpClient(request.endpoint(), request.token())) {
			active = mcp;
			if (request.cancelled().getAsBoolean()) throw new StoppedException();
			List<AgentTool> tools = mcp.listTools().stream()
					.map(t -> new AgentTool(t.name(), t.description(), t.inputSchema())).toList();
			JSONObject user = new JSONObject().put("role", "user").put("content", request.prompt())
					.put("attachments", new JSONArray(request.images().stream().map(Object::toString).toList()));
			AgentRequest turn = new AgentRequest(model, request.systemPrompt(), new JSONArray(), user, tools,
					null, request.reasoningEffort(), 0, null);
			listener.onStatus("OpenRouter · " + model);
			return provider.run(turn, AgentGuidance.stepLimit(), listener::onText, listener::onThinking,
					request.cancelled(), (id, name, args) -> {
						listener.onToolStart(id, name, args);
						McpClient.CallResult result;
						try {
							result = mcp.callTool(name, args, Duration.ofMinutes(16), true);
						} catch (IOException failure) {
							if (request.cancelled().getAsBoolean()) throw new StoppedException();
							result = new McpClient.CallResult("Tool failed: " + failure.getMessage(), true);
						}
						listener.onToolEnd(id, name, result.isError(), result.text(), result.images());
						return new OpenRouterAgentProvider.ToolOutput(McpAgent.excerpt(result.text(), 16_000),
								result.images().stream().limit(4).toList());
					});
		} catch (AgentProvider.CancelledException e) {
			throw new StoppedException();
		} catch (Exception failure) {
			if (request.cancelled().getAsBoolean()) throw new StoppedException();
			throw failure;
		} finally {
			active = null;
		}
	}
}
