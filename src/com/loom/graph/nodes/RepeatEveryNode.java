package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.RepeatableNode;

public class RepeatEveryNode extends RepeatableNode {
    {
        nodeDescription = "Repeats downstream execution indefinitely with a sleep of intervalMs before each iteration until the loop is broken or graph execution stops.";
    }


	public RepeatEveryNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "intervalMs", IOState.INPUT, true));
	}

	int intervalMs = 10;

	@Override
	public void execute() {

		intervalMs = getAttributeValueAs("intervalMs", Integer.class);

		try {
			Thread.sleep(intervalMs);
		} catch (Exception e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
		super.execute();
	}

	@Override
	public boolean canRepeat() {
		// TODO Auto-generated method stub
		return true && !breakLoop;
	}
}