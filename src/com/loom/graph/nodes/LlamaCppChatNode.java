package com.loom.graph.nodes;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.BaseOpenAICompatibleChatNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.llamacpp.LlamaCppUtility;

import org.json.JSONObject;

/**
 * Chat node for llama.cpp llama-server's local OpenAI-compatible API.
 */
public class LlamaCppChatNode extends BaseOpenAICompatibleChatNode {
    {
        nodeDescription = "Sends chat requests to a llama.cpp-compatible server with optional context length and repeat penalty, plus inherited history, image, streaming, reasoning, and structured-output settings.";
    }

	public LlamaCppChatNode(Graph graph) {
		super(graph, LlamaCppUtility.DEFAULT_HOST_URL);
		category = Constants.CATAGORY_LLAMACPP;

		Attribute context = new Attribute(this, Integer.class, "context", IOState.INPUT, false);
		context.setValue(4096);
		addAttribute(context);

		Attribute repeatPenalty = new Attribute(this, Double.class, "repeatPenalty", IOState.INPUT, false);
		repeatPenalty.setValue(1.1);
		addAttribute(repeatPenalty);
	}

	@Override
	protected String localModelBackend() {
		return "llamacpp";
	}

	@Override
	protected String getMaxTokensPayloadKey() {
		return "n_predict";
	}

	@Override
	protected void addProviderPayloadOptions(JSONObject payload) {
		Integer context = getAttributeValueAs("context", Integer.class);
		Double repeatPenalty = getAttributeValueAs("repeatPenalty", Double.class);
		if (context != null) {
			payload.put("num_ctx", context);
		}
		if (repeatPenalty != null) {
			payload.put("repeat_penalty", repeatPenalty);
		}
	}
}
