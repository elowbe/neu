package com.loom.graph.nodes;

import org.json.JSONArray;

import com.loom.NodeDiscovery;
import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class GetAllNodesNode extends Node {
    {
        nodeDescription = "Returns a JSONArray of fully qualified discoverable node class names, excluding script-only nodes.";
    }

	public GetAllNodesNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONArray.class, "nodeClasses", IOState.OUTPUT, true));
	}

	@Override
	public void execute() {
		JSONArray classes = new JSONArray(NodeLoader.getAllNodeClassNames(false));
		getAttribute("nodeClasses").setValue(classes);
		getAttribute("enabled_").setValue(isEnabled());
		getAttribute("_sync").setValue(getAttribute("sync").getValue());
	}
}