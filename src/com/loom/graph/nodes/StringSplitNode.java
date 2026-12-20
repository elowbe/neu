package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "split", "tokenize", "explode" })
public class StringSplitNode extends BaseStringOperationNode {
    {
        nodeDescription = "Splits input using delimiter as a Java regular expression and outputs String[], using Java's default handling that drops trailing empty segments.";
    }

    public StringSplitNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "delimiter", IOState.INPUT, true));
        addAttribute(new Attribute(this, String[].class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        String delimiter = (String) getAttribute("delimiter").getValue();
        if (input != null && delimiter != null) {
            String[] result = input.split(delimiter);
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}