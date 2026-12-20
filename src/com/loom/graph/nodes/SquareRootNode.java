package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "sqrt", "root" })
public class SquareRootNode extends BaseMathNode {
    {
        nodeDescription = "Returns the square root of a nonnegative numeric input, or NaN for a negative or missing value.";
    }

    public SquareRootNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double value = Double.valueOf(getAttribute("value").getValue().toString());
        if (value != null && value >= 0) {
            setOutput(Math.sqrt(value));
        } else {
            setOutput(Double.NaN);
        }
    }
}