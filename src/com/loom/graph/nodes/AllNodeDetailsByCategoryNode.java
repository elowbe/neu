package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AllNodeDetailsByCategoryNode extends Node {
    {
        nodeDescription = "Generates documentation for all discoverable node types, grouped by category, including descriptions and terminal details; also outputs node and category counts.";
    }

    
    public AllNodeDetailsByCategoryNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        
        addAttribute(new Attribute(this, String.class, "documentation", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "nodeCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "categoryCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String documentation = NodeLoader.getAllNodeDetailsByCategory();
            getAttribute("documentation").setValue(documentation);
            
            // Get node count
            int nodeCount = NodeLoader.getAllNodeClasses(false).size();
            getAttribute("nodeCount").setValue(nodeCount);
            
            // Count unique categories by creating temporary instances
            java.util.Set<String> categories = new java.util.HashSet<>();
            for (Class<?> nodeClass : NodeLoader.getAllNodeClasses(false)) {
                try {
                    com.loom.graph.Graph tempGraph = new com.loom.graph.Graph();
                    com.loom.graph.Node tempNode = NodeLoader.createNewNode(nodeClass.getName(), tempGraph);
                    if (tempNode != null) {
                        String category = (tempNode.category != null) ? tempNode.category : "UNCATEGORIZED";
                        categories.add(category);
                    }
                } catch (Exception ignored) {
                    categories.add("ERROR");
                }
            }
            getAttribute("categoryCount").setValue(categories.size());
            
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error generating categorized node details: " + e.getMessage());
            getAttribute("documentation").setValue(null);
            getAttribute("nodeCount").setValue(null);
            getAttribute("categoryCount").setValue(null);
        }
    }
} 