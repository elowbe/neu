package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.loom.CliChatUtil;
import com.loom.CliChatUtil.ImageEditResult;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Edits an image with Codex's built-in ImageGen tool. Authentication comes from
 * the locally installed Codex CLI's logged-in session, so this node neither
 * needs nor accepts an API key.
 * <p>
 * {@code imageModel} prefers GPT Image 2.5 Sunburst and offers Flare. Explicit
 * selection is currently unsupported by the subscription tool and produces an
 * error; select {@code auto} to accept Codex's available image model. The
 * existing {@code model} input controls the Codex conversation, not image_gen.
 * <p>
 * {@code referenceImages} optionally accepts a single image or a List/array of
 * images that are attached alongside {@code inputImage} as edit references.
 */
public class OpenaiImageEditNode extends Node {
    {
        nodeDescription = "Edits a supplied image from a text prompt, optionally guided by additional reference images (a single image or a List/array), through the authenticated Codex CLI image workflow and returns the resulting image with progress/status text. Image-model selection is constrained by the CLI's automatic selection.";
    }


	public OpenaiImageEditNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "referenceImages", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, true));

		addAttribute(new Attribute(this, String.class, "imageModel", IOState.INPUT, false,
				CliChatUtil.DEFAULT_IMAGE_EDIT_MODEL).setOptions(CliChatUtil.IMAGE_EDIT_MODEL_OPTIONS));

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
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		List<BufferedImage> images = new ArrayList<>();
		images.add(inputImage);
		addImages(getAttribute("referenceImages").getValue(), images);
		String prompt = getAttributeValueAs("prompt", String.class);
		String model = getAttributeValueAs("model", String.class);
		String imageModel = getAttributeValueAs("imageModel", String.class);
		String reasoningEffort = getAttributeValueAs("reasoningEffort", String.class);

		setAttribute("outputImage", null);
		setAttribute("status", "Starting Codex image edit...");
		setAttribute("error", null);

		try {
			if (inputImage == null) {
				throw new IllegalArgumentException("An input image is required.");
			}
			StringBuilder status = new StringBuilder();
			ImageEditResult result = CliChatUtil.editImageViaCodex(model, imageModel, prompt, images, reasoningEffort, delta -> {
				status.append(delta);
				setAttribute("status", status.toString());
			});

			setAttribute("outputImage", result.getImage());
			setAttribute("status", "Image edit complete (Codex automatic image model; Sunburst/Flare selection unavailable).");
		} catch (Exception e) {
			String message = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName()
					: e.getMessage();
			setAttribute("outputImage", null);
			setAttribute("status", "Error: " + message);
			setAttribute("error", message);
			e.printStackTrace();
		}
	}

	private static void addImages(Object value, List<BufferedImage> images) {
		if (value instanceof BufferedImage image) {
			images.add(image);
		} else if (value instanceof Iterable<?> iterable) {
			for (Object item : iterable) {
				addImages(item, images);
			}
		} else if (value instanceof Object[] array) {
			for (Object item : array) {
				addImages(item, images);
			}
		}
	}
}
