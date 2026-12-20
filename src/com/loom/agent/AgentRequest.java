package com.loom.agent;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One user turn for a provider.
 *
 * @param history         chat messages before {@code userMessage} (display format)
 * @param userMessage     the message being answered, with its attachments
 * @param claudeConfigDir CLAUDE_CONFIG_DIR bound to the session, or null for the default
 * @param effort          thinking effort (see {@link AgentProviderType#effortLevels()}), or null for
 *                        the backend's default
 * @param maxThinkingTokens reasoning budget in tokens, or 0 for none
 * @param ollamaOptions   Ollama model options (num_ctx, temperature, ...), or null
 */
public record AgentRequest(String model, String systemPrompt, JSONArray history, JSONObject userMessage,
		List<AgentTool> tools, String claudeConfigDir, String effort, int maxThinkingTokens,
		JSONObject ollamaOptions) {

	public AgentRequest(String model, String systemPrompt, JSONArray history, JSONObject userMessage,
			List<AgentTool> tools, String claudeConfigDir) {
		this(model, systemPrompt, history, userMessage, tools, claudeConfigDir, null, 0, null);
	}
}
