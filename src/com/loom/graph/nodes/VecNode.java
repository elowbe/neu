package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VecNode extends Node {
    {
        nodeDescription = "Creates a Float[] vector of configurable size from 1 to 32, dynamically adding component inputs x, y, z, w, v5, and onward; returns null when any required component is missing.";
    }

	private static final int DEFAULT_SIZE = 2;
	private static final int MIN_SIZE = 1;
	private static final int MAX_SIZE = 32;

	public VecNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "size", IOState.INPUT, true, DEFAULT_SIZE));
		addAttribute(new Attribute(this, Float[].class, "output", IOState.OUTPUT, false));

		int size = getSafeSize();
		ensureVectorInputs(size);
	}

	@Override
	public void execute() {
		int size = getSafeSize();
		ensureVectorInputs(size);

		Float[] result = new Float[size];
		for (int i = 0; i < size; i++) {
			String label = indexToLabel(i);
			Float value = getAttributeValueAs(label, Float.class);
			if (value == null) {
				getAttribute("output").setValue(null);
				return;
			}
			result[i] = value;
		}

		getAttribute("output").setValue(result);
	}

	private int getSafeSize() {
		Integer size = getAttributeValueAs("size", Integer.class);
		if (size == null) {
			return DEFAULT_SIZE;
		}
		if (size < MIN_SIZE) {
			return MIN_SIZE;
		}
		if (size > MAX_SIZE) {
			return MAX_SIZE;
		}
		return size;
	}

	private void ensureVectorInputs(int size) {
		Set<String> desired = new HashSet<String>();
		for (int i = 0; i < size; i++) {
			desired.add(indexToLabel(i));
		}

		// Remove extra vector inputs not in desired set
		ArrayList<Attribute> attrs = getAttributes();
		for (Iterator<Attribute> it = attrs.iterator(); it.hasNext();) {
			Attribute a = it.next();
			if (a.isInput() && isVectorInputLabel(a.label) && desired.contains(a.label) == false) {
				it.remove();
			}
		}

		// Add any missing desired inputs
		for (String label : desired) {
			if (getAttribute(label) == null) {
				addAttribute(new Attribute(this, Float.class, label, IOState.INPUT, true));
			}
		}
	}

	private boolean isVectorInputLabel(String label) {
		return label.equals("x") || label.equals("y") || label.equals("z") || label.equals("w") || label.startsWith("v");
	}

	private String indexToLabel(int index) {
		switch (index) {
			case 0:
				return "x";
			case 1:
				return "y";
			case 2:
				return "z";
			case 3:
				return "w";
			default:
				return "v" + (index + 1);
		}
	}
}



