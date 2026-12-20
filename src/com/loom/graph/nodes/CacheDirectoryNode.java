package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the per-user base directory where application caches should be stored. */
public class CacheDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the operating system's cache directory and returns its File, path, and existence flag without creating it.";
    }

	public CacheDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.CACHE);
	}
}
