package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.CliChatUtil;
import com.loom.CliChatUtil.ImageGenerationResult;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Generates an image with Codex's built-in ImageGen tool. Authentication comes
 * from the locally installed Codex CLI's logged-in session, so this node neither
 * needs nor accepts an API key.
 */
public class OpenaiImageGenerationNode extends Node {
    {
        nodeDescription = "Generates an image from a text prompt through the authenticated Codex CLI image workflow, returning the image and generation status; supports model and reasoning-effort settings.";
    }


	public OpenaiImageGenerationNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, true));

		Attribute model = new Attribute(this, String.class, "model", IOState.INPUT, false);
		model.setValue("gpt-5.6-sol");
		addAttribute(model);

		Attribute reasoningEffort = new Attribute(this, String.class, "reasoningEffort", IOState.INPUT, false);
		reasoningEffort.setValue("medium");
		addAttribute(reasoningEffort);

		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String prompt = getAttributeValueAs("prompt", String.class);
		String model = getAttributeValueAs("model", String.class);
		String reasoningEffort = getAttributeValueAs("reasoningEffort", String.class);

		setAttribute("outputImage", null);
		setAttribute("status", "Starting Codex image generation...");
		setAttribute("error", null);

		try {
			StringBuilder status = new StringBuilder();
			ImageGenerationResult result = CliChatUtil.generateImageViaCodex(model, prompt, reasoningEffort, delta -> {
				status.append(delta);
				setAttribute("status", status.toString());
			});

			setAttribute("outputImage", result.getImage());
			setAttribute("status", "Image generation complete.");
		} catch (Exception e) {
			String message = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName()
					: e.getMessage();
			setAttribute("outputImage", null);
			setAttribute("status", "Error: " + message);
			setAttribute("error", message);
			e.printStackTrace();
		}
	}
}
