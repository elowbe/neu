package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;

/** Lightweight regression test. */
public final class OpenaiImageEditNodeTest {
	@Test
	void regression() {
		OpenaiImageEditNode node = new OpenaiImageEditNode(new Graph());

		checkAttribute(node, "inputImage", BufferedImage.class, true, true);
		checkAttribute(node, "prompt", String.class, true, true);
		checkAttribute(node, "imageModel", String.class, true, false);
		checkAttribute(node, "model", String.class, true, false);
		checkAttribute(node, "reasoningEffort", String.class, true, false);
		checkAttribute(node, "outputImage", BufferedImage.class, false, false);
		checkAttribute(node, "status", String.class, false, false);
		check(node.getAttribute("apiKey") == null, "the subscription-backed node must not expose an API key");
		check("gpt-5.6-sol".equals(node.getAttributeValueAs("model", String.class)),
				"the model default must match OpenaiChatNode");
		check("medium".equals(node.getAttributeValueAs("reasoningEffort", String.class)),
				"reasoning effort must have a usable default");
		check("gpt-image-2.5-sunburst".equals(node.getAttributeValueAs("imageModel", String.class)),
				"image editing must prefer GPT Image 2.5 Sunburst independently of the conversation model");
		check(node.getAttribute("imageModel").getOptions().equals(java.util.List.of(
				"gpt-image-2.5-sunburst", "gpt-image-2.5-flare", "auto")),
				"the dropdown must offer both GPT Image 2.5 variants and explicit automatic selection");

		for (String imageModel : java.util.List.of("gpt-image-2.5-sunburst", "gpt-image-2.5-flare")) {
			BufferedImage input = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
			node.setAttribute("inputImage", input);
			node.setAttribute("prompt", "Make the background blue.");
			node.setAttribute("imageModel", imageModel);
			node.setAttribute("outputImage", input);
			node.execute();
			check(node.getAttributeValueAs("outputImage", BufferedImage.class) == null,
					"unsupported model selection must clear any stale output");
			String error = node.getAttributeValueAs("error", String.class);
			check(error != null && error.contains(imageModel) && error.contains("imageModel to auto"),
					"unsupported selection must name the requested model and explain the subscription option");
			check(node.getAttributeValueAs("status", String.class).equals("Error: " + error),
					"unsupported selection must not be reported as a successful image edit");
		}

		System.out.println("OpenAI image edit node tests passed");
	}

	private static void checkAttribute(OpenaiImageEditNode node, String label, Class<?> type, boolean input,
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
