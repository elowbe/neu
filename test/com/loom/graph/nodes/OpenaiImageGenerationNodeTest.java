package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;

/** Lightweight regression test. */
public final class OpenaiImageGenerationNodeTest {
	@Test
	void regression() {
		OpenaiImageGenerationNode node = new OpenaiImageGenerationNode(new Graph());

		checkAttribute(node, "prompt", String.class, true, true);
		checkAttribute(node, "model", String.class, true, false);
		checkAttribute(node, "reasoningEffort", String.class, true, false);
		checkAttribute(node, "outputImage", BufferedImage.class, false, false);
		checkAttribute(node, "status", String.class, false, false);
		check(node.getAttribute("inputImage") == null, "the generation node must not require an input image");
		check(node.getAttribute("apiKey") == null, "the subscription-backed node must not expose an API key");
		check("gpt-5.6-sol".equals(node.getAttributeValueAs("model", String.class)),
				"the model default must match OpenaiChatNode");
		check("medium".equals(node.getAttributeValueAs("reasoningEffort", String.class)),
				"reasoning effort must have a usable default");

		System.out.println("OpenAI image generation node tests passed");
	}

	private static void checkAttribute(OpenaiImageGenerationNode node, String label, Class<?> type, boolean input,
			boolean required) {
		Attribute attribute = node.getAttribute(label);
		check(attribute != null, label + " attribute must exist");
		check(attribute.getType() == type, label + " must use " + type.getName());
		check(attribute.isInput() == input, label + " must have the expected IO direction");
		check(attribute.required == required, label + " must have the expected required flag");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
