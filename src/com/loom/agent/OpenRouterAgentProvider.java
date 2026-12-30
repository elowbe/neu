package com.loom.agent;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.agent.stats.AgentStats;
import com.loom.openrouter.OpenRouterClient;

/** Native OpenRouter function calling for both graph tools and Neu's MCP tools. */
public final class OpenRouterAgentProvider implements AgentProvider {
	private final OpenRouterClient client;
	private volatile boolean cancelled;

	public OpenRouterAgentProvider() {
		this(new OpenRouterClient());
	}

	public OpenRouterAgentProvider(OpenRouterClient client) {
		this.client = client;
	}

	@Override
	public void cancel() {
		cancelled = true;
		client.cancel();
	}

	public record ToolOutput(String text, List<String> images) {}

	@FunctionalInterface
	public interface ToolHandler {
		ToolOutput call(String id, String name, JSONObject arguments) throws Exception;
	}

	@Override
	public String run(AgentRequest request, AgentEvents events) throws Exception {
		return run(request, 40, events::onText, events::onReasoning, events::isCancelled, (id, name, args) -> {
			AgentToolResult result = events.callTool(name, args);
			return new ToolOutput(result.modelText(), result.imageSources());
		});
	}

	public String run(AgentRequest request, int limit, Consumer<String> text, Consumer<String> reasoning,
			BooleanSupplier stopped, ToolHandler handler) throws Exception {
		String model = request.model();
		if (model == null || model.isBlank()) model = OpenRouterClient.DEFAULT_MODEL;
		JSONArray messages = new JSONArray();
		if (request.systemPrompt() != null && !request.systemPrompt().isBlank())
			messages.put(message("system", request.systemPrompt()));
		for (JSONObject previous : AgentTranscript.modelMessages(request.history())) {
			switch (AgentTranscript.role(previous)) {
			case "user" -> messages.put(userMessage(previous));
			case "system", "developer" -> messages.put(message("system", AgentTranscript.assistantText(previous)));
			case "tool", "function" -> messages.put(message("tool", AgentTranscript.toolText(previous))
					.put("tool_call_id", previous.getString("tool_call_id")));
			default -> messages.put(message("assistant", AgentTranscript.assistantText(previous))
					.put("tool_calls", previous.optJSONArray("tool_calls")));
			}
		}
		messages.put(userMessage(request.userMessage()));
		JSONObject body = new JSONObject().put("model", model).put("messages", messages).put("stream", true);
		JSONArray tools = new JSONArray();
		for (AgentTool tool : request.tools()) tools.put(tool.toFunctionJson());
		if (!tools.isEmpty()) body.put("tools", tools);

		String effort = AgentProviderType.OPENROUTER.normalizeEffort(request.effort());
		if ("off".equals(effort)) body.put("reasoning", new JSONObject().put("effort", "none"));
		else if (request.maxThinkingTokens() > 0)
			body.put("reasoning", new JSONObject().put("max_tokens", request.maxThinkingTokens()));
		else if (effort != null) body.put("reasoning", new JSONObject().put("effort", effort));

		for (int step = 0; ; step++) {
			checkCancelled(stopped);
			boolean wrapUp = limit > 0 && step >= limit;
			if (wrapUp) {
				body.remove("tools");
				messages.put(message("user", "Step limit reached. Summarize what you did and what remains without calling more tools."));
			}
			JSONObject response;
			try {
				response = client.complete(body, text, reasoning);
			} catch (Exception failure) {
				checkCancelled(stopped);
				throw failure;
			}
			checkCancelled(stopped);
			JSONObject usage = response.optJSONObject("usage");
			if (usage != null) {
				JSONObject details = usage.optJSONObject("prompt_tokens_details");
				AgentStats.reportedTokens("openrouter:" + model, usage.optLong("prompt_tokens"),
						details == null ? 0 : details.optLong("cached_tokens"), usage.optLong("completion_tokens"),
						usage.optDouble("cost"));
			}
			JSONObject choice = response.getJSONArray("choices").getJSONObject(0);
			JSONObject assistant = choice.getJSONObject("message");
			JSONArray calls = assistant.optJSONArray("tool_calls");
			if (calls == null || calls.isEmpty()) {
				String answer = assistant.optString("content");
				if (answer.isBlank()) throw new IOException("OpenRouter returned no answer (" + choice.optString("finish_reason") + ").");
				return answer;
			}
			if (wrapUp || !"tool_calls".equals(choice.optString("finish_reason")))
				throw new IOException("OpenRouter did not finish the tool request. No tools from this reply ran.");
			messages.put(assistant);
			List<String> images = new ArrayList<>();
			for (int i = 0; i < calls.length(); i++) {
				checkCancelled(stopped);
				JSONObject call = calls.getJSONObject(i);
				String id = call.getString("id");
				JSONObject function = call.getJSONObject("function");
				String name = function.getString("name");
				if (request.tools().stream().noneMatch(tool -> tool.name().equals(name)))
					throw new IOException("OpenRouter requested an unavailable tool: " + name);
				JSONObject arguments = new JSONObject(function.getString("arguments"));
				ToolOutput result = handler.call(id, name, arguments);
				messages.put(message("tool", result.text()).put("tool_call_id", id));
				images.addAll(result.images());
			}
			// All tool_call_ids must be answered before sending the images as user content.
			if (!images.isEmpty()) messages.put(withImages("Images returned by the tools:", images));
		}
	}

	private void checkCancelled(BooleanSupplier stopped) throws CancelledException {
		if (cancelled || stopped.getAsBoolean()) throw new CancelledException();
	}

	private static JSONObject message(String role, Object content) {
		return new JSONObject().put("role", role).put("content", content);
	}

	private static JSONObject userMessage(JSONObject message) {
		return withImages(AgentTranscript.userText(message), AgentTranscript.imageSources(message));
	}

	private static JSONObject withImages(String text, List<String> sources) {
		JSONArray parts = new JSONArray().put(new JSONObject().put("type", "text").put("text", text));
		for (String source : sources) {
			AgentMedia.EncodedImage image = AgentMedia.encodeForModel(source);
			if (image != null) {
				String url = "data:" + image.mimeType() + ";base64," + image.base64();
				parts.put(new JSONObject().put("type", "image_url").put("image_url", new JSONObject().put("url", url)));
			}
		}
		return message("user", parts.length() > 1 ? parts : text);
	}
}
