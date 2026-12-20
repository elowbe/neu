package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class PoissonRandomNode extends BaseRandomNode {
    {
        nodeDescription = "Samples a nonnegative Poisson-distributed integer with positive mean lambda using the product-of-uniforms algorithm; writes it to the inherited output terminal.";
    }

    public PoissonRandomNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "lambda", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        initializeRandom();
        Double lambda = Double.valueOf(getAttribute("lambda").getValue().toString());
        if (lambda != null && lambda > 0) {
            int result = getPoissonRandom(lambda);
            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }

    private int getPoissonRandom(double lambda) {
        double L = Math.exp(-lambda);
        double p = 1.0;
        int k = 0;

        do {
            k++;
            p *= random.nextDouble();
        } while (p > L);

        return k - 1;
    }
}