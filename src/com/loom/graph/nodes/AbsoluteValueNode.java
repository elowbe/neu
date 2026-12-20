package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "abs", "magnitude" })
public class AbsoluteValueNode extends BaseMathNode {
    {
        nodeDescription = "Returns the absolute value of the numeric input; returns NaN when the input is missing.";
    }

    public AbsoluteValueNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double value = getAttributeValueAs("value", Double.class);
        if (value != null) {
            setOutput(Math.abs(value));
        } else {
            setOutput(Double.NaN);
        }
    }
}