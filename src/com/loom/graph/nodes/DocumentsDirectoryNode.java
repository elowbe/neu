package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's documents directory. */
public class DocumentsDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the user's documents directory and returns its File, path, and existence flag without creating it.";
    }

	public DocumentsDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.DOCUMENTS);
	}
}
