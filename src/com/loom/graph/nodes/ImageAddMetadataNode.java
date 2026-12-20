package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.Map;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageAddMetadataNode extends Node {
	{
		nodeDescription = "Saves an image (BufferedImage or image file path) as a PNG with JSON metadata embedded as text chunks: each top-level key becomes a chunk, strings verbatim and other values as JSON. Existing PNGs keep their pixels and unrelated chunks. Blank outputPath writes <name>_metadata.png beside a source file or a temp file. Returns the file path, PNG bytes, and image.";
		category = "Image";
	}

	public ImageAddMetadataNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "image", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "metadata", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, byte[].class, "pngBytes", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Map<String, String> entries = PngTextMetadata.entriesFromJson(getAttribute("metadata").getValue());
			if (entries.isEmpty()) {
				setError("metadata must be a non-empty JSON object");
				return;
			}
			PngTextMetadata.Result result = PngTextMetadata.write(getAttribute("image").getValue(), entries,
					getAttributeValueAs("outputPath", String.class));
			setAttributeValue("filePath", result.path.toString());
			setAttributeValue("pngBytes", result.bytes);
			setAttributeValue("outputImage", result.image);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error adding image metadata: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("filePath", null);
		setAttributeValue("pngBytes", null);
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}
