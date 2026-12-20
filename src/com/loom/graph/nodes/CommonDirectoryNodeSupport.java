package com.loom.graph.nodes;

import java.io.File;
import java.nio.file.Path;

import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/** Shared output wiring for nodes that expose a common operating-system directory. */
final class CommonDirectoryNodeSupport {
	private CommonDirectoryNodeSupport() {
	}

	static void addOutputs(Node node) {
		node.category = "System";
		node.addAttribute(new Attribute(node, File.class, "directory", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, String.class, "path", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, Boolean.class, "exists", IOState.OUTPUT, false));
	}

	static void execute(Node node, CommonDirectoryType type) {
		try {
			Path path = CommonDirectoryResolver.resolve(type);
			File directory = path.toFile();
			node.setAttribute("directory", directory);
			node.setAttribute("path", path.toString());
			node.setAttribute("exists", directory.isDirectory());
			node.setAttribute("error", null);
		} catch (RuntimeException e) {
			node.setAttribute("directory", null);
			node.setAttribute("path", "");
			node.setAttribute("exists", false);
			node.setAttribute("error", "Could not resolve directory: " + e.getMessage());
		}
	}
}
