package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "lowercase", "lower" })
public class StringToLowerCaseNode extends BaseStringOperationNode {
    {
        nodeDescription = "Converts input to lowercase using Java's default locale.";
    }

    public StringToLowerCaseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        if (input != null) {
            setOutput(input.toLowerCase());
        } else {
            setOutput(null);
        }
    }
}