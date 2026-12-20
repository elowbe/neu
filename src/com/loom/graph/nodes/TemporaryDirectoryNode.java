package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;

public class TemporaryDirectoryNode extends Node {
    {
        nodeDescription = "Creates a unique graph-managed temporary directory with an optional prefix and returns its File and absolute path.";
    }

	public TemporaryDirectoryNode(Graph graph) {
		super(graph);
		category = "System";
		addAttribute(new Attribute(this, String.class, "prefix", IOState.INPUT, false));
		addAttribute(new Attribute(this, File.class, "directory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "path", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String prefix = (String) getAttribute("prefix").getValue();
		
		// Use default prefix if none provided
		if (prefix == null || prefix.isEmpty()) {
			prefix = "temp_";
		}

		try {
			File tempDir = getGraph().createTempDirectory(prefix);
			getAttribute("directory").setValue(tempDir);
			getAttribute("path").setValue(tempDir.getAbsolutePath());
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			getAttribute("directory").setValue(null);
			getAttribute("path").setValue(null);
			getAttribute("error").setValue("Failed to create temporary directory: " + e.getMessage());
		}
	}
}



