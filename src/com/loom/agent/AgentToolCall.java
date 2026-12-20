package com.loom.agent;

import org.json.JSONObject;

/** One tool use requested by the model, as published on UiAgentChatNode's toolCall output. */
public record AgentToolCall(String callId, String tool, JSONObject arguments, String sessionId, String provider,
		String model) {

	public AgentToolCall {
		arguments = arguments == null ? new JSONObject() : arguments;
	}

	public JSONObject toJson() {
		JSONObject json = new JSONObject();
		json.put("callId", callId);
		json.put("tool", tool);
		json.put("arguments", arguments);
		json.put("sessionId", sessionId);
		json.put("provider", provider);
		json.put("model", model);
		return json;
	}
}
