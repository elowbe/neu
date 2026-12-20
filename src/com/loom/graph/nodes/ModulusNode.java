package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "modulo", "mod", "remainder", "%" })
public class ModulusNode extends BaseMathNode {
    {
        nodeDescription = "Returns Java's floating-point remainder a%b; outputs NaN for a missing operand or zero divisor.";
    }

    public ModulusNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "a", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "b", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double a = Double.valueOf(getAttribute("a").getValue().toString());
        Double b = Double.valueOf(getAttribute("b").getValue().toString());
        if (a != null && b != null && b != 0) {
            setOutput(a % b);
        } else {
            setOutput(Double.NaN);
        }
    }
} 