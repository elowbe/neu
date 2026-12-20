package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import java.util.Collection;
import java.util.Map;

@NodeAliases({ "size", "length", "count", "len" })
public class CollectionSizeNode extends Node {
    {
        nodeDescription = "Returns the size of a Collection or Map, the length of a JSONArray or Java array, or the character count of a String.";
    }

	public CollectionSizeNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "size", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object input = getAttributeValueAs("input", Object.class);
		
		if (input == null) {
			setError("Input is null");
			return;
		}

		try {
			int size = calculateSize(input);
			setAttributeValue("size", size);
			setAttributeValue("error", null);
		} catch (IllegalArgumentException e) {
			setError(e.getMessage());
		}
	}

	private int calculateSize(Object input) {
		if (input instanceof Collection) {
			return ((Collection<?>) input).size();
		}
		if (input instanceof Map) {
			return ((Map<?, ?>) input).size();
		}
		if (input instanceof JSONArray) {
			return ((JSONArray) input).length();
		}
		if (input.getClass().isArray()) {
			return java.lang.reflect.Array.getLength(input);
		}
		if (input instanceof String) {
			return ((String) input).length();
		}
		throw new IllegalArgumentException("Unsupported type: " + input.getClass().getName() +
			". Supported types are: Collection, Map, JSONArray, Array, String");
	}

	private void setError(String message) {
		setAttributeValue("size", null);
		setAttributeValue("error", message);
	}
}