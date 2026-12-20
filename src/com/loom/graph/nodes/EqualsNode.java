package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "string equals", "same text", "==" })
public class EqualsNode extends Node {
    {
        nodeDescription = "Compares two string inputs for exact equality, treating two null values as equal, and outputs equal.";
    }

    public EqualsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "value1", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "value2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "equal", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object value1 = getAttribute("value1").getValue();
        Object value2 = getAttribute("value2").getValue();

        boolean isEqual = (value1 == null && value2 == null) || (value1 != null && value1.equals(value2));
        getAttribute("equal").setValue(isEqual);
    }
}