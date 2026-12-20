package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "cos" })
public class CosineNode extends BaseMathNode {
    {
        nodeDescription = "Returns the cosine of angle, interpreted in radians.";
    }

    public CosineNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "angle", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double angle = Double.valueOf(getAttribute("angle").getValue().toString());
        if (angle != null) {
            setOutput(Math.cos(angle));
        } else {
            setOutput(Double.NaN);
        }
    }
}