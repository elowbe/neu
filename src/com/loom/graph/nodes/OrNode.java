package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "or", "||", "either" })
public class OrNode extends Node {
    {
        nodeDescription = "Returns the logical OR of two Boolean inputs; clears output when either is missing.";
    }

    public OrNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Boolean.class, "input1", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "input2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
    	Boolean input1 = getAttributeValueAs("input1", Boolean.class);
		Boolean input2 = getAttributeValueAs("input2", Boolean.class);
        if (input1 != null && input2 != null) {
            getAttribute("output").setValue(input1 || input2);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}