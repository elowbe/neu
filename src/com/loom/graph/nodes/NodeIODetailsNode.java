package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class NodeIODetailsNode extends Node {
    {
        nodeDescription = "Returns a named node type's purpose and detailed terminal documentation, including types, defaults, and options, through NodeLoader.";
    }

    
    public NodeIODetailsNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        
        addAttribute(new Attribute(this, String.class, "className", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "details", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String className = getAttributeValueAs("className", String.class);
        
        if (className == null || className.trim().isEmpty()) {
            getAttribute("error").setValue("Class name cannot be empty");
            getAttribute("details").setValue(null);
            return;
        }
        
        try {
            String details = NodeLoader.getNodeIODetails(className.trim());
            getAttribute("details").setValue(details);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error getting node details: " + e.getMessage());
            getAttribute("details").setValue(null);
        }
    }
} 