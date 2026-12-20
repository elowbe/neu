package com.loom.graph.nodes;

import org.json.JSONObject;

import com.loom.agent.AgentToolResult;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AgentToolResponseNode extends Node {
	{
		nodeDescription = "Answers one tool of a UiAgentChatNode. Place it downstream of the chat's toolCall output and set "
				+ "tool to the tool's name (leave it empty to answer every tool without its own response node); when the "
				+ "agent calls that tool only the nodes leading to this response node (and those after it) run. response "
				+ "is sent back to the AI as JSON: {\"type\":\"text\",\"text\":...}, {\"type\":\"image\"|\"video\"|"
				+ "\"audio\"|\"file\",\"source\":path/url/data-url}, {\"type\":\"link\",\"url\":...,\"title\":...}, "
				+ "{\"type\":\"json\",\"data\":...}, {\"type\":\"error\",\"text\":...} or {\"content\":[parts]}; any other "
				+ "object is passed as structured data, and plain text, images, videos and files are converted "
				+ "automatically. Media are shown to the user in the chat.";
	}

	public AgentToolResponseNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "tool", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "toolCall", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "response", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "sent", IOState.OUTPUT, false));
		setAttribute("tool", "");
	}

	@Override
	public void reset() {
		super.reset();
		setAttribute("response", null);
	}

	@Override
	public void execute() {
		UiAgentChatNode.PendingToolCall pending = findPendingCall();
		if (pending == null) {
			getAttribute("sent").setValue(false);
			getAttribute("error").setValue("No agent tool call is waiting for this response. Connect it downstream of "
					+ "a UiAgentChatNode's toolCall output.");
			return;
		}
		boolean delivered = pending.complete(AgentToolResult.from(getAttribute("response").getValue()));
		getAttribute("sent").setValue(delivered);
	}

	/**
	 * The tool name this node answers, or null when the name is wired dynamically (it
	 * then acts as a fallback for every tool).
	 */
	public String getConfiguredTool() {
		Attribute tool = getAttribute("tool");
		if (tool.getConnected() != null) {
			return null;
		}
		Object configured = properties.has("quick_tool") ? properties.opt("quick_tool") : tool.getValue();
		return configured == null || configured == JSONObject.NULL ? "" : String.valueOf(configured).trim();
	}

	private UiAgentChatNode.PendingToolCall findPendingCall() {
		Object call = getAttribute("toolCall").getValue();
		if (call instanceof JSONObject json && json.has("callId")) {
			UiAgentChatNode.PendingToolCall pending = UiAgentChatNode.pendingCall(getGraph(), json.optString("callId"));
			if (pending != null) {
				return pending;
			}
		}
		return UiAgentChatNode.pendingCallForRoute(getGraph(), getExecutionRoute());
	}
}
