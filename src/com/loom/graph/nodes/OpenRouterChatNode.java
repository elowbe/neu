package com.loom.graph.nodes;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.BaseOpenAICompatibleChatNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;
import com.loom.openrouter.OpenRouterClient;

@NodeAliases({"openrouter", "openrouter chat"})
public final class OpenRouterChatNode extends BaseOpenAICompatibleChatNode {
	private final Set<OpenRouterClient> active = ConcurrentHashMap.newKeySet();

	@Override
	public void onGraphReset() {
		active.forEach(OpenRouterClient::cancel);
		super.onGraphReset();
	}

	public OpenRouterChatNode(Graph graph) {
		super(graph, OpenRouterClient.BASE_URL);
		category = "openrouter";
		nodeDescription = "Chat with an OpenRouter model by ID (default openrouter/auto). Uses apiKey or OPENROUTER_API_KEY. "
				+ "Supports images, history, streaming, structured output and extraParams. Returns text, reasoning, usage and tool calls.";
		getAttribute("model").required = false;
		setAttributeValue("model", OpenRouterClient.DEFAULT_MODEL);
		// Let the selected model choose its own sampling and generation defaults.
		for (String name : new String[] { "temperature", "topP", "topK", "maxTokens" }) setAttributeValue(name, null);
		addAttribute(new Attribute(this, JSONArray.class, "toolCalls", IOState.OUTPUT, false));
	}

	@Override
	protected JSONObject buildPayload(String model) {
		return super.buildPayload(model.isBlank() ? OpenRouterClient.DEFAULT_MODEL : model.strip());
	}

	@Override
	protected LocalChatCompletionResult complete(String serverUrl, String apiKey, JSONArray messages,
			JSONObject payload, JSONArray newChatlog, boolean stream) throws Exception {
		setAttribute("toolCalls", new JSONArray());
		for (String name : new String[] { "usage", "finishReason", "reasoningOutput", "finalReasoning" })
			setAttribute(name, null);
		payload.put("messages", messages).put("stream", stream);
		StringBuilder text = new StringBuilder();
		StringBuilder reasoning = new StringBuilder();
		int index = findAssistantMessageIndex(newChatlog);
		OpenRouterClient client = new OpenRouterClient(serverUrl, apiKey);
		active.add(client);
		JSONObject response;
		try {
			response = client.complete(payload,
					piece -> updateStreamingOutputs(this, newChatlog, index, text.append(piece).toString()),
					piece -> setAttribute("reasoningOutput", reasoning.append(piece).toString()));
		} finally {
			active.remove(client);
		}
		LocalChatCompletionResult result = parseNonStreamingResponseForNode(response);
		JSONObject assistant = response.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
		if (index >= 0) newChatlog.put(index, assistant.put("content", result.content));
		JSONArray calls = assistant.optJSONArray("tool_calls");
		if (calls != null) setAttribute("toolCalls", calls);
		return result;
	}
}
