package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's music directory. */
public class MusicDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the user's music directory and returns its File, path, and existence flag without creating it.";
    }

	public MusicDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.MUSIC);
	}
}
