package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "random", "rand", "random number" })
public class UniformRandomNode extends BaseRandomNode {
    {
        nodeDescription = "Samples a uniformly distributed Double using min+(max-min)*U for U in [0,1), normally giving values from min inclusive to max exclusive.";
    }

    public UniformRandomNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "min", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "max", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        initializeRandom();
        Double min = Double.valueOf(getAttribute("min").getValue().toString());
        Double max = Double.valueOf(getAttribute("max").getValue().toString());
        if (min != null && max != null) {
            double result = min + (max - min) * random.nextDouble();
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}