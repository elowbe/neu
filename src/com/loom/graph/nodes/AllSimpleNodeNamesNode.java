package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AllSimpleNodeNamesNode extends Node {
    {
        nodeDescription = "Returns sorted unique discoverable node type names, one per line, with the Node suffix removed.";
    }

    public AllSimpleNodeNamesNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        addAttribute(new Attribute(this, String.class, "simpleNodeNames", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String names = NodeLoader.getAllSimpleNodeNames();
            getAttribute("simpleNodeNames").setValue(names);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error generating simple node names: " + e.getMessage());
            getAttribute("simpleNodeNames").setValue(null);
        }
    }
} 