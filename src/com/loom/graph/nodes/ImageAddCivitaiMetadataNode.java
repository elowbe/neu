package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageAddCivitaiMetadataNode extends Node {
	{
		nodeDescription = "Saves an image as a PNG with A1111-style generation 'parameters' metadata that CivitAI reads on upload: prompt, negative prompt, steps, sampler, schedule type, CFG, seed, size (from the image), model and hash, clip skip, LoRA hashes, CivitAI resources (modelVersionId list) and any extra key/values. Blank outputPath writes <name>_metadata.png beside a source file or a temp file. Returns the file path, PNG bytes, image, and the parameters text.";
		category = "Image";
	}

	public ImageAddCivitaiMetadataNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "image", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "negativePrompt", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "steps", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "sampler", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "scheduleType", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "cfgScale", IOState.INPUT, false));
		addAttribute(new Attribute(this, Long.class, "seed", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "clipSkip", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "modelHash", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "loraHashes", IOState.INPUT, false)); // {"loraName": "hash"}
		addAttribute(new Attribute(this, JSONArray.class, "civitaiResources", IOState.INPUT, false)); // [{"type":"checkpoint","modelVersionId":123}]
		addAttribute(new Attribute(this, JSONObject.class, "extraParameters", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, byte[].class, "pngBytes", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "parameters", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			PngTextMetadata.Source source = PngTextMetadata.load(getAttribute("image").getValue());
			String parameters = buildParameters(source.image);
			PngTextMetadata.Result result = PngTextMetadata.write(source, Map.of("parameters", parameters),
					getAttributeValueAs("outputPath", String.class));

			setAttributeValue("filePath", result.path.toString());
			setAttributeValue("pngBytes", result.bytes);
			setAttributeValue("outputImage", result.image);
			setAttributeValue("parameters", parameters);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error adding CivitAI metadata: " + e.getMessage());
		}
	}

	String buildParameters(BufferedImage image) {
		StringBuilder text = new StringBuilder(text("prompt"));
		String negative = text("negativePrompt");
		if (!negative.isEmpty()) {
			text.append("\nNegative prompt: ").append(negative);
		}

		List<String> fields = new ArrayList<>();
		add(fields, "Steps", PngTextMetadata.formatNumber(this, "steps"));
		add(fields, "Sampler", text("sampler"));
		add(fields, "Schedule type", text("scheduleType"));
		add(fields, "CFG scale", PngTextMetadata.formatNumber(this, "cfgScale"));
		add(fields, "Seed", PngTextMetadata.formatNumber(this, "seed"));
		add(fields, "Size", image.getWidth() + "x" + image.getHeight());
		add(fields, "Model hash", text("modelHash"));
		add(fields, "Model", text("model"));
		add(fields, "Clip skip", PngTextMetadata.formatNumber(this, "clipSkip"));
		add(fields, "Lora hashes", loraHashes());

		JSONObject extra = PngTextMetadata.toJsonObject(getAttribute("extraParameters").getValue());
		if (extra != null) {
			for (String key : extra.keySet()) {
				Object value = extra.get(key);
				if (value != JSONObject.NULL) {
					add(fields, key, value.toString());
				}
			}
		}

		Object resources = PngTextMetadata.toJson(getAttribute("civitaiResources").getValue());
		if (resources instanceof JSONObject) {
			resources = new JSONArray().put(resources);
		}
		if (resources instanceof JSONArray && !((JSONArray) resources).isEmpty()) {
			// CivitAI parses this field as raw JSON, so it is not quoted like other values.
			fields.add("Civitai resources: " + resources);
		}

		if (!fields.isEmpty()) {
			text.append('\n').append(String.join(", ", fields));
		}
		return text.toString();
	}

	private String loraHashes() {
		Object value = PngTextMetadata.toJson(getAttribute("loraHashes").getValue());
		if (!(value instanceof JSONObject)) {
			return value == null ? "" : value.toString();
		}
		JSONObject hashes = (JSONObject) value;
		List<String> pairs = new ArrayList<>();
		for (String name : hashes.keySet()) {
			pairs.add(name + ": " + hashes.get(name));
		}
		return String.join(", ", pairs);
	}

	/** Adds an A1111 'Key: value' field, quoting values that contain separators. */
	private static void add(List<String> fields, String key, String value) {
		if (value == null || value.isBlank()) {
			return;
		}
		value = value.trim();
		if (value.contains(",") || value.contains(":") || value.contains("\n") || value.contains("\"")) {
			value = JSONObject.quote(value);
		}
		fields.add(key + ": " + value);
	}

	private String text(String attribute) {
		return getAttributeValueAs(attribute, String.class).trim();
	}

	private void setError(String message) {
		setAttributeValue("filePath", null);
		setAttributeValue("pngBytes", null);
		setAttributeValue("outputImage", null);
		setAttributeValue("parameters", null);
		setAttributeValue("error", message);
	}
}
