package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's videos directory (Movies on macOS). */
public class VideosDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the user's videos directory and returns its File, path, and existence flag without creating it.";
    }

	public VideosDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.VIDEOS);
	}
}
