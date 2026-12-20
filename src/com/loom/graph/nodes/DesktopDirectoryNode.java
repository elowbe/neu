package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the current user's desktop directory. */
public class DesktopDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the user's desktop directory and returns its File, path, and existence flag without creating it.";
    }

	public DesktopDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.DESKTOP);
	}
}
