package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class IsSameObject extends Node {
    {
        nodeDescription = "Compares two input references using Java identity (==), including two null references as equal; does not compare their contents.";
    }

    public IsSameObject(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "object1", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "object2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "is-same-object", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object value1 = getAttribute("object1").getValue();
        Object value2 = getAttribute("object2").getValue();

        boolean isEqual = (value1 == null && value2 == null) || (value1 != null && value1 == value2);
        getAttribute("is-same-object").setValue(isEqual);
    }
}