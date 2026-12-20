package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;

import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageAddComfyuiWorkflowNode extends Node {
	{
		nodeDescription = "Saves an image as a PNG carrying a ComfyUI workflow, exactly like ComfyUI's SaveImage, so dropping the file into ComfyUI reloads the graph. Editable workflows (with a nodes array) go in the 'workflow' chunk and API prompts (node id -> class_type) in the 'prompt' chunk; either input accepts either format. Blank outputPath writes <name>_metadata.png beside a source file or a temp file.";
		category = Constants.CATAGORY_COMFYUI;
	}

	public ImageAddComfyuiWorkflowNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "image", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "workflow", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "apiPrompt", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, byte[].class, "pngBytes", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Map<String, String> entries = new LinkedHashMap<>();
			addWorkflow(entries, PngTextMetadata.toJsonObject(getAttribute("apiPrompt").getValue()));
			addWorkflow(entries, PngTextMetadata.toJsonObject(getAttribute("workflow").getValue()));
			if (entries.isEmpty()) {
				setError("Provide a workflow and/or apiPrompt JSON");
				return;
			}
			PngTextMetadata.Result result = PngTextMetadata.write(getAttribute("image").getValue(), entries,
					getAttributeValueAs("outputPath", String.class));
			setAttributeValue("filePath", result.path.toString());
			setAttributeValue("pngBytes", result.bytes);
			setAttributeValue("outputImage", result.image);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error adding ComfyUI workflow: " + e.getMessage());
		}
	}

	/** Files the JSON under ComfyUI's 'workflow' or 'prompt' key depending on its shape. */
	static void addWorkflow(Map<String, String> entries, JSONObject json) {
		if (json == null || json.isEmpty()) {
			return;
		}
		entries.put(isEditableWorkflow(json) ? "workflow" : "prompt", json.toString());
	}

	static boolean isEditableWorkflow(JSONObject json) {
		return json.has("nodes") && json.opt("nodes") instanceof org.json.JSONArray;
	}

	private void setError(String message) {
		setAttributeValue("filePath", null);
		setAttributeValue("pngBytes", null);
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}
