package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the per-user base directory where machine-local application data should be stored. */
public class LocalApplicationDataDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the operating system's local application-data directory and returns its File, path, and existence flag without creating it.";
    }

	public LocalApplicationDataDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.LOCAL_APPLICATION_DATA);
	}
}
