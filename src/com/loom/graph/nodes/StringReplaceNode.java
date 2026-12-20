package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "replace", "substitute" })
public class StringReplaceNode extends BaseStringOperationNode {
    {
        nodeDescription = "Replaces every literal occurrence of target in input with replacement; does not interpret target as a regular expression.";
    }

    public StringReplaceNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "target", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "replacement", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue().toString();
        String target = (String) getAttribute("target").getValue().toString();
        String replacement = (String) getAttribute("replacement").getValue().toString();
        if (input != null && target != null && replacement != null) {
            setOutput(input.replace(target, replacement));
        } else {
            setOutput(null);
        }
    }
}