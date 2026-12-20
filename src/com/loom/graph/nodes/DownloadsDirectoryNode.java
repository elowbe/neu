package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's downloads directory. */
public class DownloadsDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the user's downloads directory and returns its File, path, and existence flag without creating it.";
    }

	public DownloadsDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.DOWNLOADS);
	}
}
