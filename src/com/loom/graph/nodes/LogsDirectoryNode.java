package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Returns the per-user base directory where application logs should be stored. */
public class LogsDirectoryNode extends Node {
    {
        nodeDescription = "Resolves the platform's logs directory and returns its File, path, and existence flag without creating it.";
    }

	public LogsDirectoryNode(Graph graph) {
		super(graph);
		CommonDirectoryNodeSupport.addOutputs(this);
	}

	@Override
	public void execute() {
		CommonDirectoryNodeSupport.execute(this, CommonDirectoryType.LOGS);
	}
}
