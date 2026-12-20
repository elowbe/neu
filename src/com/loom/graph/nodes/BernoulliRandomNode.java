package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class BernoulliRandomNode extends BaseRandomNode {
    {
        nodeDescription = "Samples a Boolean whose probability of being true is the supplied probability between zero and one. The inherited output terminal is declared Double, although this node writes a Boolean.";
    }

	public BernoulliRandomNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Double.class, "probability", IOState.INPUT, true));
	}

	@Override
	public void execute() {
		initializeRandom();
		Double probability = getAttributeValueAs("probability", Double.class);
		if (probability != null && probability >= 0 && probability <= 1) {
			boolean result = random.nextDouble() < probability;
			getAttribute("output").setValue(result);
		} else {
			getAttribute("output").setValue("");
		}
	}
}