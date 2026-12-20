package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.util.List;
import java.util.stream.Collectors;

public class NodeListNode extends Node {
    {
        nodeDescription = "Returns discoverable node classes as newline-separated fully qualified names and simple names, sorted alphabetically, plus the total count.";
    }

    
    public NodeListNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        
        addAttribute(new Attribute(this, String.class, "nodeList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "simpleNameList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "nodeCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            List<String> allClassNames = NodeLoader.getAllNodeClassNames(false);
            allClassNames.sort(String::compareToIgnoreCase);
            
            // Full class names, one per line
            String nodeList = String.join("\n", allClassNames);
            getAttribute("nodeList").setValue(nodeList);
            
            // Simple names only, one per line
            String simpleNameList = allClassNames.stream()
                .map(className -> {
                    int lastDot = className.lastIndexOf('.');
                    return (lastDot >= 0) ? className.substring(lastDot + 1) : className;
                })
                .collect(Collectors.joining("\n"));
            getAttribute("simpleNameList").setValue(simpleNameList);
            
            getAttribute("nodeCount").setValue(allClassNames.size());
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error getting node list: " + e.getMessage());
            getAttribute("nodeList").setValue(null);
            getAttribute("simpleNameList").setValue(null);
            getAttribute("nodeCount").setValue(null);
        }
    }
} 