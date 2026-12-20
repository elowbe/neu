package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the per-user base directory where application configuration should be stored. */
public class ConfigurationDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the operating system's configuration directory and returns its File, path, and existence flag without creating it.";
    }

	public ConfigurationDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.CONFIGURATION);
	}
}
