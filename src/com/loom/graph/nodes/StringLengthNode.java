package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "length", "len", "character count" })
public class StringLengthNode extends BaseStringOperationNode {
    {
        nodeDescription = "Returns the Java string length in UTF-16 code units; clears output for missing input.";
    }

    public StringLengthNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        if (input != null) {
            getAttribute("output").setValue(input.length());
        } else {
            getAttribute("output").setValue(null);
        }
    }
}