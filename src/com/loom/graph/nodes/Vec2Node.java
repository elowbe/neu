package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class Vec2Node extends Node {
    {
        nodeDescription = "Packs x and y into a two-element Float[] vector in that order.";
    }

    public Vec2Node(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Float.class, "x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float[].class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Float x = getAttributeValueAs("x", Float.class);
        Float y = getAttributeValueAs("y", Float.class);
        
        if (x == null || y == null) {
            getAttribute("output").setValue(null);
            return;
        }

        Float[] result = new Float[]{x, y};
        getAttribute("output").setValue(result);
    }
}