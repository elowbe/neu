package com.loom.graph.nodes;

import com.loom.Constants;
import com.loom.graph.BaseOpenAICompatibleChatNode;
import com.loom.graph.Graph;

/**
 * Chat node for LM Studio's local OpenAI-compatible API.
 */
public class LMStudioChatNode extends BaseOpenAICompatibleChatNode {
    {
        nodeDescription = "Sends chat-completion requests to an OpenAI-compatible LM Studio server, defaulting to localhost:1234. Supports history, images, streaming, reasoning, structured output, and sampling options inherited from the shared chat client.";
    }

	public static final String DEFAULT_SERVER_URL = "http://localhost:1234";

	public LMStudioChatNode(Graph graph) {
		super(graph, DEFAULT_SERVER_URL);
		category = Constants.CATAGORY_LMSTUDIO;
	}

	@Override
	protected String localModelBackend() {
		return "lmstudio";
	}
}
