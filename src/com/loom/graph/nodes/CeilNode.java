package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "ceiling", "round up" })
public class CeilNode extends BaseMathNode {
    {
        nodeDescription = "Rounds a numeric value upward to the smallest integer-valued Double greater than or equal to it.";
    }

    public CeilNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double value = Double.valueOf(getAttribute("value").getValue().toString());
        if (value != null) {
            setOutput(Math.ceil(value));
        } else {
            setOutput(Double.NaN);
        }
    }
}