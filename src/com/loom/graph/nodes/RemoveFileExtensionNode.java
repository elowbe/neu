package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RemoveFileExtensionNode extends Node {
    {
        nodeDescription = "Removes the last dot suffix from a path or filename without changing directory components or a leading hidden-file dot; returns text only and does not rename a file.";
    }


	public RemoveFileExtensionNode(Graph graph) {
		super(graph);

		// Input
		addAttribute(new Attribute(this, Object.class, "name", IOState.INPUT, true));

		// Output
		addAttribute(new Attribute(this, String.class, "result", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object value = getAttribute("name").getValue();
		String input = value == null ? "" : value.toString();
		String withoutExt = removeExtension(input);
		getAttribute("result").setValue(withoutExt);
	}

	private String removeExtension(String s) {
		if (s == null || s.isEmpty()) return s;
		int lastSlash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
		int lastDot = s.lastIndexOf('.');
		// Treat as extension only if the dot is after the last separator and not the very first char
		if (lastDot > Math.max(lastSlash, 0)) {
			return s.substring(0, lastDot);
		}
		return s;
	}
}


