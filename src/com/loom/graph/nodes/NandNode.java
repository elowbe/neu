package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "nand", "not and" })
public class NandNode extends Node {
    {
        nodeDescription = "Returns the logical negation of input1 AND input2; clears output if either Boolean is missing.";
    }

    public NandNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Boolean.class, "input1", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "input2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Boolean input1 = (Boolean) getAttribute("input1").getValue();
        Boolean input2 = (Boolean) getAttribute("input2").getValue();
        if (input1 != null && input2 != null) {
            getAttribute("output").setValue(!(input1 && input2));
        } else {
            getAttribute("output").setValue(null);
        }
    }
}