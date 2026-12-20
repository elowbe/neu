package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "pow", "exponent", "exponentiation", "raise to power", "square", "^" })
public class PowerNode extends BaseMathNode {
    {
        nodeDescription = "Raises base to exponent using Math.pow and returns a Double.";
    }

    public PowerNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "base", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "exponent", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double base = Double.valueOf(getAttribute("base").getValue().toString());
        Double exponent = Double.valueOf(getAttribute("exponent").getValue().toString());
        if (base != null && exponent != null) {
            setOutput(Math.pow(base, exponent));
        } else {
            setOutput(Double.NaN);
        }
    }
}