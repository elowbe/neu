package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AllSimpleNodeIOsNode extends Node {
    {
        nodeDescription = "Returns the sorted node catalog with each type's description and non-system input/output terminal names.";
    }

    public AllSimpleNodeIOsNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        addAttribute(new Attribute(this, String.class, "simpleNodeIOs", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String lines = NodeLoader.getAllSimpleNodeIOs();
            getAttribute("simpleNodeIOs").setValue(lines);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error generating simple node IOs: " + e.getMessage());
            getAttribute("simpleNodeIOs").setValue(null);
        }
    }
} 