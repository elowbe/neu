package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "sin" })
public class SineNode extends BaseMathNode {
    {
        nodeDescription = "Returns the sine of angle, interpreted in radians.";
    }

    public SineNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "angle", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double angle = Double.valueOf(getAttribute("angle").getValue().toString());
        if (angle != null) {
            setOutput(Math.sin(angle));
        } else {
            setOutput(Double.NaN);
        }
    }
}