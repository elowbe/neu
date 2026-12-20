package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "tan" })
public class TangentNode extends BaseMathNode {
    {
        nodeDescription = "Returns the tangent of angle, interpreted in radians.";
    }

    public TangentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "angle", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double angle = Double.valueOf(getAttribute("angle").getValue().toString());
        if (angle != null) {
            setOutput(Math.tan(angle));
        } else {
            setOutput(Double.NaN);
        }
    }
}