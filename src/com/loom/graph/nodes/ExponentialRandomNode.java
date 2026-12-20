package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class ExponentialRandomNode extends BaseRandomNode {
    {
        nodeDescription = "Samples an exponential random value with positive rate lambda using -log(1-U)/lambda; clears the output for an invalid rate.";
    }

    public ExponentialRandomNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "lambda", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        initializeRandom();
        Double lambda =  Double.valueOf(getAttribute("lambda").getValue().toString());
        if (lambda != null && lambda > 0) {
            double result = -Math.log(1 - random.nextDouble()) / lambda;
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}