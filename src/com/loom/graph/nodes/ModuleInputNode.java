package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;

import com.loom.graph.Attribute;
import com.loom.graph.BaseOpenAICompatibleChatNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ModuleInputNode extends Node {
    {
        nodeDescription = "Defines a named, typed external input for a containing ModuleNode and passes its value input to output. Numeric types are normalized to Double.";
    }

	public String label;
	public Class<?> type;

	public ModuleInputNode(Graph graph, String label, Class<?> type) {
		super(graph);
		this.label = label;
		this.type = type;

		addAttribute(new Attribute(this, type, "value", IOState.INPUT, false));
		addAttribute(new Attribute(this, type, "output", IOState.OUTPUT, true));
		properties.put("label", label);
		properties.put("type", type.getName());
	}

	@Override
	public void addAttribute(Attribute attr) {
		if (attr != null && attr.isInput()) {
			attr.required = false;
		}
		super.addAttribute(attr);
	}

	public void execute() {
		Object value = getAttribute("value").getValue();
		if (type == BufferedImage.class && value != null && !(value instanceof BufferedImage)) {
			// Editors, the web UI and MCP hand images over as base64, data URLs,
			// paths or bytes; image consumers expect a decoded BufferedImage.
			ArrayList<BufferedImage> images = new ArrayList<>();
			BaseOpenAICompatibleChatNode.collectImages(value, images, 0);
			if (images.size() == 1) {
				value = images.get(0);
			}
		}
		getAttribute("output").setValue(value);
	}

	
	public void setType(Class<?> type) {
		if (type == null) type = Object.class;
		if (Number.class.isAssignableFrom(type) || (type.isPrimitive() && type != boolean.class)) type = Double.class;
		this.type = type;
		Attribute value = getAttribute("value");
		Attribute output = getAttribute("output");
		if (value != null) value.setType(type);
		if (output != null) output.setType(type);
		properties.put("type", type.getName());
	}
	


	public void setLabel(String string) {
		// TODO Auto-generated method stub
		this.label = string;
		properties.put("label", string);
	}
}
