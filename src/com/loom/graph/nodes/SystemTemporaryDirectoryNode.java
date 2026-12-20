package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the operating system's temporary-directory root without creating a child directory. */
public class SystemTemporaryDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the system temporary-directory location and returns its File, path, and existence flag without creating a new directory.";
    }

	public SystemTemporaryDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.TEMPORARY);
	}
}
