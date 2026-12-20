package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VecColorNode extends Node {
    {
        nodeDescription = "Clamps red, green, blue, and alpha to zero through one and packs them into an RGBA Float[] for shader/color parameters.";
    }

    public VecColorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Float.class, "red", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "green", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "blue", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "alpha", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float[].class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Float r = clamp(getAttributeValueAs("red", Float.class));
        Float g = clamp(getAttributeValueAs("green", Float.class));
        Float b = clamp(getAttributeValueAs("blue", Float.class));
        Float a = clamp(getAttributeValueAs("alpha", Float.class));
        
        if (r == null || g == null || b == null || a == null) {
            getAttribute("output").setValue(null);
            return;
        }

        Float[] result = new Float[]{r, g, b, a};
        getAttribute("output").setValue(result);
    }

    private Float clamp(Float value) {
        if (value == null) return null;
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}