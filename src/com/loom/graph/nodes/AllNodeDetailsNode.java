package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AllNodeDetailsNode extends Node {
    {
        nodeDescription = "Generates descriptions and detailed input/output documentation for every discoverable node type and outputs the total node count.";
    }

    
    public AllNodeDetailsNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        
        addAttribute(new Attribute(this, String.class, "documentation", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "nodeCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String documentation = NodeLoader.getAllNodeDetails();
            getAttribute("documentation").setValue(documentation);
            
            // Extract node count from the documentation if possible
            int nodeCount = NodeLoader.getAllNodeClasses(false).size();
            getAttribute("nodeCount").setValue(nodeCount);
            
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error generating all node details: " + e.getMessage());
            getAttribute("documentation").setValue(null);
            getAttribute("nodeCount").setValue(null);
        }
    }
} 