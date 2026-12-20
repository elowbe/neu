package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class StringIndexNode extends BaseStringOperationNode {
    {
        nodeDescription = "Returns the zero-based first occurrence of searchString in input using String.indexOf, or -1 when absent.";
    }

    public StringIndexNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchString", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        String searchString = (String) getAttribute("searchString").getValue();
        if (input != null && searchString != null) {
            int result = input.indexOf(searchString);
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
} 