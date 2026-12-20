package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class Vec4Node extends Node {
    {
        nodeDescription = "Packs x, y, z, and w into a four-element Float[] vector in that order.";
    }

    public Vec4Node(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Float.class, "x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "z", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "w", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float[].class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Float x = getAttributeValueAs("x", Float.class);
        Float y = getAttributeValueAs("y", Float.class);
        Float z = getAttributeValueAs("z", Float.class);
        Float w = getAttributeValueAs("w", Float.class);
        
        if (x == null || y == null || z == null || w == null) {
            getAttribute("output").setValue(null);
            return;
        }

        Float[] result = new Float[]{x, y, z, w};
        getAttribute("output").setValue(result);
    }
}