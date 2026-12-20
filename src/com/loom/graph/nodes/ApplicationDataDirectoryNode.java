package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the per-user base directory where roaming application data should be stored. */
public class ApplicationDataDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the operating system's application-data directory and returns it as a File and path string, plus whether the directory exists; does not create it.";
    }

	public ApplicationDataDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.APPLICATION_DATA);
	}
}
