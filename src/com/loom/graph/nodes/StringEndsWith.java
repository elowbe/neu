package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class StringEndsWith extends BaseStringOperationNode {
    {
        nodeDescription = "Returns whether input ends with searchString using case-sensitive string comparison.";
    }

    public StringEndsWith(Graph graph) {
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
            boolean result = input.endsWith(searchString);
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}