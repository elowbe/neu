package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's pictures directory. */
public class PicturesDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the user's pictures directory and returns its File, path, and existence flag without creating it.";
    }

	public PicturesDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.PICTURES);
	}
}
