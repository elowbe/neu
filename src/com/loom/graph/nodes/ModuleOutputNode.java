package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ModuleOutputNode extends Node {
    {
        nodeDescription = "Defines a named, typed external output for a containing ModuleNode. The parent module reads this node's value terminal; execute itself performs no work.";
    }

	public String label;
	public Class<?> type;

	public ModuleOutputNode(Graph graph, String label, Class<?> type) {
		super(graph);
		this.label = label;
		this.type = type;
		addAttribute(new Attribute(this, type, "value", IOState.INPUT, false));
		properties.put("label", label);
		properties.put("type", type.getName());
	}

	public void execute() {
		// getAttribute("output").setValue(getAttribute("text").getValue());
	}

	public void setType(Class<?> type) {
		if (type == null) type = Object.class;
		if (Number.class.isAssignableFrom(type) || (type.isPrimitive() && type != boolean.class)) type = Double.class;
		this.type = type;
		Attribute value = getAttribute("value");
		if (value != null) value.setType(type);
		properties.put("type", type.getName());
	}

	public void setLabel(String string) {
		// TODO Auto-generated method stub
		this.label = string;
		properties.put("label", string);
	}
}
