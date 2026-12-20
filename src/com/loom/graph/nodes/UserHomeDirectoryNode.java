package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's home directory. */
public class UserHomeDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the current user's home directory and returns its File, path, and existence flag without creating it.";
    }

	public UserHomeDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.HOME);
	}
}
