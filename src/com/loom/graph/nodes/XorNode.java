package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "xor", "exclusive or" })
public class XorNode extends Node {
    {
        nodeDescription = "Returns true when exactly one of the two Boolean inputs is true; clears output when either input is missing.";
    }

    public XorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Boolean.class, "input1", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "input2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, false));
        category = Constants.CATAGORY_LOGIC;
    }

    @Override
    public void execute() {
    	Boolean input1 = getAttributeValueAs("input1", Boolean.class);
		Boolean input2 = getAttributeValueAs("input2", Boolean.class);
        if (input1 != null && input2 != null) {
            getAttribute("output").setValue(input1 ^ input2);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}