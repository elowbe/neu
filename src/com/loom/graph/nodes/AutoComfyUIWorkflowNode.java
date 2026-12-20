package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.FileUtil;
import com.jinteractive.media.Video;
import com.loom.Constants;
import com.loom.comfyui.ComfyWorkflowProcessor;
import com.loom.comfyui.InputInfo;
import com.loom.comfyui.JsonNodeManipulator;
import com.loom.comfyui.LoomComfyUI;
import com.loom.comfyui.NodeInfo;
import com.loom.comfyui.NodeInputParser;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * ComfyUI workflow node that builds Loom inputs/outputs from a workflow JSON and
 * executes it via the ComfyUI API. It accepts both API prompts and the normal,
 * editable ComfyUI workflow format. Native subgraphs are recursively flattened
 * to arbitrary-depth execution IDs (for example {@code 12:7:3}), including
 * promoted widget values and native mute/bypass modes.
 * <p>
 * The {@code edits} input supports programmatic {@code add}, {@code set},
 * {@code connect}, {@code disconnect}, {@code bypass}, and
 * {@code disable/remove} operations. {@code workflowOverride} can replace the
 * dropped workflow at run time, and {@code preparedPrompt} exposes the exact
 * prompt sent to ComfyUI.
 */
public class AutoComfyUIWorkflowNode extends Node {
    {
        nodeDescription = "Executes a ComfyUI workflow with dynamically exposed workflow inputs. Accepts workflow overrides, edits, bypass/disable selections, and image/video/model inputs; outputs the prepared prompt and returned images, videos, files, and models.";
    }


	JSONObject workflow;

	List<com.loom.comfyui.NodeInfo> nodeInfo;
	HashMap<Attribute, NodeInfo> nodeMap;
	HashMap<Attribute, InputInfo> inputMap;
	Set<Attribute> workflowAttributes;
	Attribute workflowOverrideInput, editsInput, bypassNodesInput, disableNodesInput;
	Attribute preparedPromptOutput, sourceWorkflowOutput;
	Attribute modelsOutput, model0Output, modelPathOutput;
	Attribute outputsOutput, imagesOutput, image0Output, videosOutput, video0Output, filesOutput, file0Output;

	public AutoComfyUIWorkflowNode(Graph graph, JSONObject workflow) {
		this(graph, workflow, null);
	}

	public AutoComfyUIWorkflowNode(Graph graph, JSONObject workflow, JSONObject savedObjectInfo) {
		super(graph);
		category = Constants.CATAGORY_COMFYUI;
		nodeMap = new HashMap<Attribute, NodeInfo>();
		inputMap = new HashMap<Attribute, InputInfo>();
		workflowAttributes = new LinkedHashSet<>();
		this.workflow = workflow == null ? new JSONObject() : new JSONObject(workflow.toString());

		properties.put("workflow", this.workflow);
		properties.put("quick_enabled", true);
		if (savedObjectInfo != null) properties.put("workflowObjectInfo", savedObjectInfo);

		workflowOverrideInput = new Attribute(this, String.class, "workflowOverride", IOState.INPUT, false);
		editsInput = new Attribute(this, String.class, "edits", IOState.INPUT, false);
		bypassNodesInput = new Attribute(this, Object.class, "bypassNodes", IOState.INPUT, false);
		disableNodesInput = new Attribute(this, Object.class, "disableNodes", IOState.INPUT, false);
		addAttribute(workflowOverrideInput);
		addAttribute(editsInput);
		addAttribute(bypassNodesInput);
		addAttribute(disableNodesInput);

		preparedPromptOutput = new Attribute(this, JSONObject.class, "preparedPrompt", IOState.OUTPUT, true);
		sourceWorkflowOutput = new Attribute(this, JSONObject.class, "sourceWorkflow", IOState.OUTPUT, true);
		outputsOutput = new Attribute(this, ArrayList.class, "outputs", IOState.OUTPUT, true);
		imagesOutput = new Attribute(this, ArrayList.class, "images", IOState.OUTPUT, true);
		image0Output = new Attribute(this, BufferedImage.class, "image-0", IOState.OUTPUT, true);
		videosOutput = new Attribute(this, ArrayList.class, "videos", IOState.OUTPUT, true);
		video0Output = new Attribute(this, Video.class, "video-0", IOState.OUTPUT, true);
		filesOutput = new Attribute(this, ArrayList.class, "files", IOState.OUTPUT, true);
		file0Output = new Attribute(this, File.class, "file-0", IOState.OUTPUT, true);

		addAttribute(preparedPromptOutput);
		addAttribute(sourceWorkflowOutput);
		addAttribute(outputsOutput);
		addAttribute(imagesOutput);
		addAttribute(image0Output);
		addAttribute(videosOutput);
		addAttribute(video0Output);
		addAttribute(filesOutput);
		addAttribute(file0Output);
		modelsOutput = new Attribute(this, ArrayList.class, "models", IOState.OUTPUT, true);
		model0Output = new Attribute(this, File.class, "model-0", IOState.OUTPUT, true);
		modelPathOutput = new Attribute(this, String.class, "model-0-path", IOState.OUTPUT, true);
		addAttribute(modelsOutput);
		addAttribute(model0Output);
		addAttribute(modelPathOutput);
		rebuildWorkflowAttributes();
	}

	private void rebuildWorkflowAttributes() {
		try {
			boolean uiWorkflow = ComfyWorkflowProcessor.isUiWorkflow(workflow);
			JSONObject objectInfo = properties.optJSONObject("workflowObjectInfo");
			try {
				// UI workflows require definitions for conversion. API prompts can still be
				// loaded offline, but use definitions when available so their quick inputs get
				// the same dropdown choices.
				objectInfo = LoomComfyUI.getObjectInfo();
			} catch (Exception objectInfoError) {
				if (uiWorkflow && objectInfo == null) {
					throw objectInfoError;
				}
			}
			JSONObject attributePrompt = ComfyWorkflowProcessor.toApiPrompt(workflow, objectInfo);
			nodeInfo = NodeInputParser.parseNodes(attributePrompt.toString(), objectInfo);
			if (objectInfo != null) {
				JSONObject usedDefinitions = new JSONObject();
				for (NodeInfo node : nodeInfo) {
					if (objectInfo.has(node.classType))
						usedDefinitions.put(node.classType, objectInfo.get(node.classType));
				}
				properties.put("workflowObjectInfo", usedDefinitions);
			}
			properties.remove("workflowConversionWarning");
		} catch (Exception e) {
			// The node remains usable through workflowOverride/edits even if ComfyUI is
			// offline while a UI workflow is dropped. Reload once ComfyUI is available to
			// rebuild the convenience inputs.
			properties.put("workflowConversionWarning", String.valueOf(e.getMessage()));
			return;
		}
		getAttributes().removeAll(workflowAttributes);
		workflowAttributes.clear();
		nodeMap.clear();
		inputMap.clear();

		for (int i = 0; i < nodeInfo.size(); i++) {
			NodeInfo node = nodeInfo.get(i);

			node.inputs.forEach((inputName, inputInfo) -> {
				if (isFrontendOnlyVideoInput(node.classType, inputName)) {
					return;
				}
				boolean imageInput = isImageLoaderInput(node.classType, inputName);
				boolean videoInput = isVideoLoaderInput(node.classType, inputName);
				boolean modelInput = LoomComfyUI.isModelLoaderInput(node.classType, inputName);
				if (isAllowedType(inputInfo.javaType) || imageInput || videoInput || modelInput) {
					Attribute attr = new Attribute(this, inputInfo.javaType,
							node.id + ".(" + node.classType + "): " + inputName, IOState.INPUT, true);
					if (imageInput) {
						attr = new Attribute(this, BufferedImage.class,
								node.id + ".(" + node.classType + "): " + inputName, IOState.INPUT, false);
					}
					if (videoInput) {
						attr = new Attribute(this, Video.class, node.id + ".(" + node.classType + "): " + inputName,
								IOState.INPUT, true);
					}
					if (modelInput) {
						attr = new Attribute(this, File.class, node.id + ".(" + node.classType + "): " + inputName,
								IOState.INPUT, false);
					}
					if (isAllowedType(attr.getType()) && !inputInfo.options.isEmpty()) {
						attr.setOptions(inputInfo.options);
					}
					if (isAllowedType(attr.getType()) && inputInfo.optionSource != null) {
						attr.setOptionSource(inputInfo.optionSource);
						if (!attr.hasOptions()) {
							attr.setOptions(inputInfo.optionSource);
						}
					}
					attr.setValue(inputInfo.value);
					addAttribute(attr);
					workflowAttributes.add(attr);
					nodeMap.put(attr, node);
					inputMap.put(attr, inputInfo);
					// System.out.println(node.id + ": " + inputName + " > " + inputInfo.javaType +
					// " >> " + inputInfo.value +" >> " + attr);
				} else {
//					 System.err.println(node.id + ": " + inputName + " > " + inputInfo.javaType +
//					 " >> " + inputInfo.value);
				}
			});
		}
	}

	private static boolean isImageLoaderInput(String classType, String inputName) {
		return "loadimage".equalsIgnoreCase(classType) && "image".equalsIgnoreCase(inputName);
	}

	/**
	 * Custom loaders conventionally call their upload widget {@code video}; the
	 * native ComfyUI {@code LoadVideo} node calls the same logical input
	 * {@code file}. Both accept a Loom {@link Video} object.
	 */
	private static boolean isVideoLoaderInput(String classType, String inputName) {
		return classType != null && classType.toLowerCase().contains("loadvideo")
				&& ("video".equalsIgnoreCase(inputName) || "file".equalsIgnoreCase(inputName));
	}

	private static boolean isFrontendOnlyVideoInput(String classType, String inputName) {
		return "loadvideo".equalsIgnoreCase(classType) && "video-preview".equalsIgnoreCase(inputName);
	}

	/**
	 * Returns the label to show for a workflow input when its ComfyUI node has a
	 * custom title, for example {@code 3.(Hero Sampler): seed} instead of
	 * {@code 3.(KSampler): seed}. Returns {@code null} when the normal label should
	 * be shown. Display only: the attribute label keeps the class type so saved
	 * graphs and modules that reference it keep working.
	 */
	public String getDisplayLabel(Attribute attribute) {
		NodeInfo node = attribute == null ? null : nodeMap.get(attribute);
		if (node == null || node.title == null) return null;
		String title = node.title.trim();
		if (title.isEmpty() || title.equals(node.classType)) return null;
		// API prompts always carry _meta.title, defaulting to the display name; only a
		// title that differs from it was set by the user.
		JSONObject objectInfo = properties.optJSONObject("workflowObjectInfo");
		JSONObject definition = objectInfo == null ? null : objectInfo.optJSONObject(node.classType);
		if (definition != null && title.equals(definition.optString("display_name", "").trim())) return null;
		String prefix = node.id + ".(" + node.classType + "): ";
		if (!attribute.label.startsWith(prefix)) return null;
		return node.id + ".(" + title + "): " + attribute.label.substring(prefix.length());
	}

	/**
	 * Reloads the workflow to its original state and rebuilds all attributes.
	 */
	public void reloadWorkflow() {
		try {
			workflow = new JSONObject(FileUtil.readFileAsString(properties.getString("origin")));
			properties.put("workflow", workflow);
			rebuildWorkflowAttributes();
		}catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Override
	public JSONObject toJSON() {
		// Store original workflow in properties
		return super.toJSON();
	}

	private boolean isAllowedType(Class<?> type) {
		return type == String.class || type == Integer.class || type == Boolean.class || type == Long.class
				|| type == Double.class || type == Float.class || type == java.math.BigInteger.class;
	}

	/** Workflow literals are defaults, and must survive Graph.reset() without a UI. */
	@Override
	public void setInputs() {
		super.setInputs();
		for (Attribute attr : workflowAttributes) {
			if (attr.getConnected() == null && !properties.has("quick_" + attr.label)
					&& attr.getValue() == null) attr.setValue(inputMap.get(attr).value);
		}
	}

	/** Retry terminal discovery without losing existing connections or editor values. */
	public void refreshWorkflowInputs() {
		HashMap<String, Attribute> previous = new HashMap<>();
		for (Attribute attr : workflowAttributes) previous.put(attr.label, attr);
		rebuildWorkflowAttributes();
		for (Attribute attr : workflowAttributes) {
			Attribute old = previous.get(attr.label);
			if (old != null) {
				attr.setValue(old.getValue());
				if (old.getConnected() != null) attr.connect(old.getConnected());
			}
		}
	}

	public static String bufferedImageToBase64(BufferedImage image, String format) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		try {
			ImageIO.write(image, format, baos);
		} finally {
			baos.flush();
		}

		byte[] imageBytes = baos.toByteArray();
		String base64String = Base64.getEncoder().encodeToString(imageBytes);

		// Add the appropriate prefix for data URLs
		return base64String;
	}

	public void execute() {
		setAttribute("error", null);
		JSONObject source = new JSONObject(workflow.toString());
		try {
			String override = getAttributeValueAs("workflowOverride", String.class);
			if (override != null && !override.isBlank()) {
				String trimmed = override.trim();
				if (trimmed.endsWith(".json") && new File(trimmed).exists()) {
					source = new JSONObject(FileUtil.readFileAsString(trimmed));
				} else {
					source = new JSONObject(trimmed);
				}
			}
			sourceWorkflowOutput.setValue(new JSONObject(source.toString()));

			Object edits = ComfyWorkflowProcessor.mergeNodeModeEdits(
					getAttribute("edits").getValue(),
					getAttribute("bypassNodes").getValue(),
					getAttribute("disableNodes").getValue());
			JSONObject objectInfo = null;
			if (ComfyWorkflowProcessor.isUiWorkflow(source)
					|| !String.valueOf(edits).equals("{}")) {
				objectInfo = LoomComfyUI.getObjectInfo();
			}
			JSONObject prepared = ComfyWorkflowProcessor.prepare(source, objectInfo, edits);

			JsonNodeManipulator manipulator = new JsonNodeManipulator();
			manipulator.setWorkflow(prepared);

			for (Attribute attr : getAttributes()) {
				if (attr.isOutput())
					continue;

				NodeInfo info = nodeMap.get(attr);
				InputInfo inputInfo = inputMap.get(attr);
				if (info == null || inputInfo == null) {
					continue;
				}
				// Empty optional media controls retain the filename saved by ComfyUI.
				// Unchanged convenience controls must also not undo workflowOverride/edits.
				Object value = attr.getValue();
				if (value == null || (attr.getConnected() == null
						&& java.util.Objects.equals(value, inputInfo.value))) continue;
				JSONObject target = prepared.optJSONObject(info.id);
				if (target == null || !info.classType.equals(target.optString("class_type"))) continue;
				if (attr.getValue() instanceof BufferedImage) {
					manipulator.setInput(info.id, inputInfo.name,
							bufferedImageToBase64((BufferedImage) attr.getValue(), "png"));
				} else if (attr.getValue() instanceof File file
						&& LoomComfyUI.isModelLoaderInput(info.classType, inputInfo.name)) {
					manipulator.setInput(info.id, inputInfo.name, LoomComfyUI.modelFilePayload(file));
				} else if (attr.getValue() instanceof Video) {
					manipulator.setInput(info.id, inputInfo.name, ((Video) attr.getValue()).toBase64());
				} else {
					manipulator.setInput(info.id, inputInfo.name, attr.getValue());
				}
			}

			prepared = manipulator.getRoot();
			preparedPromptOutput.setValue(new JSONObject(prepared.toString()));
			LoomComfyUI.OutputResult result = LoomComfyUI.sendRequestResult(prepared, source, 60 * 60 * 24);
			if (result.error != null) {
				setAttribute("error", buildErrorString(result.error));
				return;
			}

			outputsOutput.setValue(result.outputs);
			imagesOutput.setValue(result.images);
			image0Output.setValue(result.images.isEmpty() ? null : result.images.get(0));
			videosOutput.setValue(result.videos);
			video0Output.setValue(result.videos.isEmpty() ? null : result.videos.get(0));
			modelsOutput.setValue(result.models);
			model0Output.setValue(result.models.isEmpty() ? null : result.models.get(0));
			modelPathOutput.setValue(result.models.isEmpty() ? null : result.models.get(0).getAbsolutePath());
			filesOutput.setValue(result.files);
			file0Output.setValue(result.files.isEmpty() ? null : result.files.get(0));
		} catch (Exception e) {
			setAttribute("error", "Failed to prepare ComfyUI workflow: " + e.getMessage());
		}
	}
	
	private static String buildErrorString(JSONObject errorObj) {
	    StringBuilder errorBuilder = new StringBuilder();
	    
	    // Handle the main error information
	    if (errorObj.has("error_type")) {
	        errorBuilder.append("Error Type: ").append(errorObj.getString("error_type")).append("\n");
	    }
	    if (errorObj.has("message")) {
	        errorBuilder.append("Message: ").append(errorObj.getString("message")).append("\n");
	    }
	    if (errorObj.has("details") && !errorObj.optString("details").isEmpty()) {
	        errorBuilder.append("Details: ").append(errorObj.optString("details")).append("\n");
	    }
	    
	    // Handle node errors if present
	    if (errorObj.has("node_errors")) {
	        JSONObject nodeErrors = errorObj.getJSONObject("node_errors");
	        errorBuilder.append("\nNode Errors:\n");
	        
	        Iterator<String> nodeIds = nodeErrors.keys();
	        while (nodeIds.hasNext()) {
	            String nodeId = nodeIds.next();
	            JSONObject nodeError = nodeErrors.getJSONObject(nodeId);
	            
	            errorBuilder.append("  Node ").append(nodeId).append(":\n");
	            
	            // Process errors array
	            if (nodeError.has("errors")) {
	                JSONArray errors = nodeError.getJSONArray("errors");
	                for (int i = 0; i < errors.length(); i++) {
	                    JSONObject error = errors.getJSONObject(i);
	                    errorBuilder.append("    - Type: ").append(error.getString("type")).append("\n")
	                              .append("      Message: ").append(error.getString("message")).append("\n");
	                    
	                    if (error.has("details") && !error.getString("details").isEmpty()) {
	                        errorBuilder.append("      Details: ").append(error.getString("details")).append("\n");
	                    }
	                }
	            }
	            
	            // Include dependent outputs
	            if (nodeError.has("dependent_outputs")) {
	                JSONArray dependentOutputs = nodeError.getJSONArray("dependent_outputs");
	                errorBuilder.append("    Dependent Outputs: ").append(dependentOutputs.toString()).append("\n");
	            }
	            
	            // Include class type
	            if (nodeError.has("class_type")) {
	                errorBuilder.append("    Class Type: ").append(nodeError.getString("class_type")).append("\n");
	            }
	        }
	    }
	    
	    return errorBuilder.toString().trim();
	}

}
