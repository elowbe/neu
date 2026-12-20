package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class GaussianRandomNode extends BaseRandomNode {
    {
        nodeDescription = "Samples a normally distributed Double using mean + standardDeviation*nextGaussian().";
    }

    public GaussianRandomNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "mean", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "standardDeviation", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        initializeRandom();
        Double mean =  Double.valueOf(getAttribute("mean").getValue().toString());
        Double stdDev =  Double.valueOf(getAttribute("standardDeviation").getValue().toString());
        if (mean != null && stdDev != null) {
            double result = mean + stdDev * random.nextGaussian();
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}