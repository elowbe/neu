package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.Color;

public class NeuColorNode extends Node {
    {
        nodeDescription = "Rounds red, green, and blue channel inputs to integers, clamps each to 0..255, and creates an opaque java.awt.Color.";
    }


    public NeuColorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Integer.class, "red", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "green", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "blue", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "color", IOState.OUTPUT, false));
    }

    public void execute() {
        long red = Math.round(Double.valueOf(getAttribute("red").getValue().toString()));
        long green =  Math.round(Double.valueOf(getAttribute("green").getValue().toString()));
        long blue =  Math.round(Double.valueOf(getAttribute("blue").getValue().toString()));

        Color color = new Color(clamp(red, 0, 255), clamp(green, 0, 255), clamp(blue, 0, 255));
        getAttribute("color").setValue(color);
    }

    private long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }
}
