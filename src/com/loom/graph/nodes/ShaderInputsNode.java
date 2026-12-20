package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ShaderInputsNode extends Node {
    {
        nodeDescription = "Adds or updates a named float, vector, or texture uniform entry in a shader-parameter JSONArray and returns the parameters for ShaderApplyNode. Use it for feed-forward image filters and effects in a processing pipeline or module (image in, image out, run on demand); for real-time or animated graphics (games, 3D, simulations, interactive shader art) use one UiCanvas with render(Gpu gpu) instead of re-running shader nodes in a loop.";
    }

	// Coordinate with ShaderEffectNode for texture unit allocation
	public static final int TEXTURE_UNIT_BASE = 0;
	private JSONArray parameters;

	public ShaderInputsNode(Graph graph) {
		super(graph);

		// Input attributes for existing parameters and new parameter details
		addAttribute(new Attribute(this, JSONArray.class, "existingParameters", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "paramName", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "paramType", IOState.INPUT, true));

		// Type-specific value inputs - only one should be used based on paramType
		addAttribute(new Attribute(this, Float.class, "floatValue", IOState.INPUT, false));
		addAttribute(new Attribute(this, Float[].class, "vectorValue", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "textureValue", IOState.INPUT, false));

		// Output
		addAttribute(new Attribute(this, JSONArray.class, "parameters", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			// Get input values
			String paramName = getAttributeValueAs("paramName", String.class);
			String paramType = getAttributeValueAs("paramType", String.class);
			JSONArray existingParams = null;
			if (getAttribute("existingParameters").getValue() instanceof JSONArray) {
				existingParams = (JSONArray) getAttribute("existingParameters").getValue();
			} else if (getAttribute("existingParameters").getValue() == null
					|| getAttribute("existingParameters").getValue().toString().isBlank()) {
				existingParams = new JSONArray();
			}

			// Initialize parameters array
			parameters = existingParams;

			// Validate inputs
			if (paramName == null || paramType == null) {
				setAttributeValue("error", "Parameter name and type are required");
				return;
			}

			// Create new parameter object
			JSONObject newParam = new JSONObject();
			newParam.put("name", paramName);
			newParam.put("type", paramType);

			// Set value based on parameter type
			switch (paramType.toLowerCase()) {
			case "float":
				Float floatValue = getAttributeValueAs("floatValue", Float.class);
				if (floatValue == null) {
					setAttributeValue("error", "Float value is required for float type parameter");
					return;
				}
				newParam.put("value", floatValue);
				break;

			case "vec2":
			case "vec3":
			case "vec4":
				Float[] vectorValue = getAttributeValueAs("vectorValue", Float[].class);
				if (vectorValue == null) {
					setAttributeValue("error", "Vector value is required for " + paramType + " type parameter");
					return;
				}

				int expectedLength = Integer.parseInt(paramType.substring(3));
				if (vectorValue.length != expectedLength) {
					setAttributeValue("error", paramType + " requires exactly " + expectedLength + " values");
					return;
				}

				JSONArray vectorArray = new JSONArray();
				for (Float f : vectorValue) {
					vectorArray.put(f);
				}
				newParam.put("value", vectorArray);
				break;

			case "texture":
				BufferedImage textureValue = (BufferedImage) getAttribute("textureValue").getValue();
				if (textureValue == null) {
					setAttributeValue("error", "Texture value is required for texture type parameter");
					return;
				}
				newParam.put("value", textureValue);
				break;

			default:
				setAttributeValue("error", "Unsupported parameter type: " + paramType);
				return;
			}

			// Remove any existing parameter with the same name
			for (int i = parameters.length() - 1; i >= 0; i--) {
				JSONObject param = parameters.getJSONObject(i);
				if (param.getString("name").equals(paramName)) {
					parameters.remove(i);
				}
			}

			// Add the new parameter
			parameters.put(newParam);

			// Set output values
			setAttributeValue("parameters", parameters);
			setAttributeValue("error", null);

		} catch (Exception e) {
			setAttributeValue("error", "Error processing shader parameter: " + e.getMessage());
			setAttributeValue("parameters", null);
			e.printStackTrace();
		}
	}

	@Override
	public void onGraphReset() {
		parameters = null;
	}
}