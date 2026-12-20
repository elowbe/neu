package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the per-user base directory where persistent application state should be stored. */
public class StateDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the platform's persistent state directory and returns its File, path, and existence flag without creating it.";
    }

	public StateDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.STATE);
	}
}
