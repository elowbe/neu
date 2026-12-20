package com.loom.graph.nodes;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Chats with OpenAI models through the locally installed Codex CLI. Auth comes
 * from that CLI's logged-in session, so this node neither needs nor accepts an
 * API key.
 */
public class OpenaiChatNode extends Node {
    {
        nodeDescription = "Sends a chat message and optional system/history/model/reasoning settings through the authenticated Codex CLI, publishing streamed/final text and updated history.";
    }


	public OpenaiChatNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
		Attribute model = new Attribute(this, String.class, "model", IOState.INPUT, false);
		model.setValue("gpt-5.6-sol");
		addAttribute(model);

		// Output attributes
		addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "toolCalls", IOState.OUTPUT, false));

		// Reasoning model specific attributes
		Attribute reasoningEffort = new Attribute(this, String.class, "reasoningEffort", IOState.INPUT, false);
		reasoningEffort.setValue("medium");
		addAttribute(reasoningEffort);
	}

	/**
	 * Graphs saved before the CLI switch still carry an {@code apiKey} input wired
	 * to an environment variable node. It is dead weight now, but a required input
	 * with no value would stop this node from ever running, so it is detached on
	 * the way in.
	 */
	@Override
	public void setInputs() {
		Attribute legacyApiKey = getAttribute("apiKey");
		if (legacyApiKey != null) {
			legacyApiKey.required = false;
			if (legacyApiKey.getConnected() != null) {
				legacyApiKey.disconnect();
			}
		}
		super.setInputs();
	}

	@Override
	public void execute() {
		String message = getAttributeValueAs("message", String.class);
		String system = getAttributeValueAs("system", String.class);
		String model = getAttributeValueAs("model", String.class);
		String reasoningEffort = (String) getAttribute("reasoningEffort").getValue();

		JSONArray chatlog = new JSONArray();
		Object chatlogInput = getAttribute("chatlog").getValue();

		// Parse chatlog input
		if (chatlogInput instanceof JSONArray) {
			chatlog = (JSONArray) chatlogInput;
		} else if (chatlogInput instanceof String && !((String) chatlogInput).isEmpty()) {
			try {
				chatlog = new JSONArray(chatlogInput.toString());
			} catch (Exception e) {
				System.err.println("Error parsing chatlog string to JSONArray: " + e.getMessage());
			}
		}

		try {
			// Initialize the new chatlog with existing messages
			JSONArray newChatlog = new JSONArray(chatlog.toString());

			// Add user message to chatlog
			JSONObject userMessage = new JSONObject().put("role", "user").put("content", message);
			newChatlog.put(userMessage);

			// Add an initial empty assistant message to the chatlog for streaming updates
			JSONObject assistantMessage = new JSONObject().put("role", "assistant").put("content", "");
			newChatlog.put(assistantMessage);

			// Update the newChatlog attribute with user message and empty assistant message
			setAttribute("newChatlog", newChatlog);

			final int assistantMessageIndex = newChatlog.length() - 1;
			StringBuilder fullContent = new StringBuilder();

			String aiMessage = CliChatUtil.send(CliChatUtil.Provider.CODEX, model, system, chatlog, message,
					reasoningEffort, chunk -> {
						fullContent.append(chunk);
						setAttribute("streamOutput", fullContent.toString());

						JSONObject partial = newChatlog.getJSONObject(assistantMessageIndex);
						partial.put("content", fullContent.toString());
						newChatlog.put(assistantMessageIndex, partial);
						setAttribute("newChatlog", newChatlog);
					});

			// Update the assistant message with final content
			JSONObject assistantMsg = newChatlog.getJSONObject(assistantMessageIndex);
			assistantMsg.put("content", aiMessage);
			newChatlog.put(assistantMessageIndex, assistantMsg);
			setAttribute("newChatlog", newChatlog);

			// Set output attributes
			setAttribute("streamOutput", aiMessage);
			setAttribute("finalOutput", aiMessage);
			// The CLI drives its own tools, so none are ever handed back to the graph.
			setAttribute("toolCalls", new JSONArray());

		} catch (Exception e) {
			setAttribute("streamOutput", "Error: " + e.getMessage());
			setAttribute("finalOutput", "Error: " + e.getMessage());
			setAttribute("newChatlog", new JSONArray());
			setAttribute("toolCalls", new JSONArray());
			e.printStackTrace();
		}
	}
}
