package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "uppercase", "upper" })
public class StringToUpperCaseNode extends BaseStringOperationNode {
    {
        nodeDescription = "Converts input to uppercase using Java's default locale.";
    }

    public StringToUpperCaseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String input = getAttributeValueAs("input", String.class);
        if (input != null) {
            setOutput(input.toUpperCase());
        } else {
            setOutput(null);
        }
    }
}