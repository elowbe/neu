package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class StringStartsWithNode extends BaseStringOperationNode {
    {
        nodeDescription = "Returns whether input starts with searchString using exact case-sensitive comparison.";
    }

    public StringStartsWithNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchString", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        String searchString = (String) getAttribute("searchString").getValue();
        if (input != null && searchString != null) {
            boolean result = input.startsWith(searchString);
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}