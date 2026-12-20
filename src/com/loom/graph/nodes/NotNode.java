package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "not", "negate", "invert", "!" })
public class NotNode extends Node {
    {
        nodeDescription = "Negates the Boolean input and returns null when it is missing.";
    }

    public NotNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Boolean.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
    	Boolean input = getAttributeValueAs("input", Boolean.class);
        if (input != null) {
            getAttribute("output").setValue(!input);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}