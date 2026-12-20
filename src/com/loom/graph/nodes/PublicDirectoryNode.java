package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's public sharing directory. */
public class PublicDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the operating system's public/shared user directory and returns its File, path, and existence flag without creating it.";
    }

	public PublicDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.PUBLIC);
	}
}
