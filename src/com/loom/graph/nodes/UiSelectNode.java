package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;

import com.loom.gui.LoomUiTheme;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.neo.NeoButtonDisplay;
import com.jinteractive.gui.neo.NeoSelectDisplay;

public class UiSelectNode extends BaseUINode {
    {
        nodeDescription = "Creates a labeled dropdown from comma-separated text or array/list options, defaulting to the first option when default-value is unconnected, and publishes the selected value.";
    }


	public UiSelectNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "options", IOState.INPUT, false)); // Changed to Object to accept
		addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, false));
														// multiple types
	}

	@Override
	public void execute() {
		Object optionsObj = getAttribute("options").getValue();
		String[] options = convertToStringArray(optionsObj);
		try {
			if (getAttribute("default-value").getConnected() == null) {
				getAttribute("default-value").setValue(options[0]);
			}
		} catch (Exception e) {

		}
		NeoSelectDisplay select = new NeoSelectDisplay(getCamera(), getFont(),
				getAttribute("label").getValue().toString(), options);
		getGraph().createdDisplays.add(select);
		Color color = getAttributeValueAs("color", Color.class);
		if (color != null) {
			select.color = color;
		} else {
			select.color = LoomUiTheme.PANEL_HOVER;
		}

		setUIOutput(select);
		super.execute();
	}

	private String[] convertToStringArray(Object input) {
		if (input == null) {
			return new String[0];
		}

		// Handle String[] directly
		if (input instanceof String[]) {
			return (String[]) input;
		}

		// Handle ArrayList and other List implementations
		if (input instanceof List) {
			List<?> list = (List<?>) input;
			return list.stream().map(Object::toString).toArray(String[]::new);
		}

		// Handle comma-delimited String
		if (input instanceof String) {
			String str = (String) input;
			if (str.trim().isEmpty()) {
				return new String[0];
			}
			return Arrays.stream(str.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
		}

		// Handle JSONArray
		if (input instanceof JSONArray) {
			JSONArray jsonArray = (JSONArray) input;
			String[] result = new String[jsonArray.length()];
			for (int i = 0; i < jsonArray.length(); i++) {
				result[i] = jsonArray.get(i).toString();
			}
			return result;
		}

		// Handle arrays of other types
		if (input.getClass().isArray()) {
			Object[] array = (Object[]) input;
			return Arrays.stream(array).map(Object::toString).toArray(String[]::new);
		}

		// If nothing else matches, try to convert single value to string array
		return new String[] { input.toString() };
	}
}
