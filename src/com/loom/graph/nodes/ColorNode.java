package com.loom.graph.nodes;
import com.jinteractive.main.Colors;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.Color;

public class ColorNode extends Node {
    {
        nodeDescription = "Looks up a named color through JInteractive Colors and returns the resulting java.awt.Color.";
    }


    public ColorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "color-name", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "color", IOState.OUTPUT, false));
    }

    public void execute() {
        Color color = Colors.getColor(getAttribute("color-name").getValue().toString());
        getAttribute("color").setValue(color);
    }

}
