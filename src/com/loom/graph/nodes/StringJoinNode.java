package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "join", "implode" })
public class StringJoinNode extends Node {
    {
        nodeDescription = "Concatenates firstString, middleString, and lastString in that order without adding a separator; requires all three inputs.";
    }

    public StringJoinNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "firstString", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "middleString", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "lastString", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "result", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String first = (String) getAttribute("firstString").getValue().toString();
        String middle = (String) getAttribute("middleString").getValue().toString();
        String last = (String) getAttribute("lastString").getValue().toString();

        if (first == null || middle == null || last == null) {
            getAttribute("result").setValue(null);
            return;
        }

        String result = first + middle + last;
        getAttribute("result").setValue(result);
    }
}