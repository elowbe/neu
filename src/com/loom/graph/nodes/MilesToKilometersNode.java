package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class MilesToKilometersNode extends BaseMathNode {
    {
        nodeDescription = "Converts miles to kilometers by multiplying by 1.60934.";
    }

    public MilesToKilometersNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "miles", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double miles = Double.valueOf(getAttribute("miles").getValue().toString());
        if (miles != null) {
            setOutput(miles * 1.60934);
        } else {
            setOutput(Double.NaN);
        }
    }
}