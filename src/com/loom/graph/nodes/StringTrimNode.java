package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "trim", "strip whitespace" })
public class StringTrimNode extends BaseStringOperationNode {
    {
        nodeDescription = "Removes leading and trailing characters handled by Java String.trim and returns the resulting text.";
    }

    public StringTrimNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        if (input != null) {
            setOutput(input.trim());
        } else {
            setOutput(null);
        }
    }
}