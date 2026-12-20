package com.loom.graph;

import java.util.ArrayList;

public class RepeatableNode extends Node {
    {
        nodeDescription = "Shared loop-control node that outputs and increments a zero-based iteration counter and supports descendant resets, completion checks, and breakLoop. The base implementation itself does not repeat.";
    }

	public int iterationIndex;
	public boolean breakLoop;

	public RepeatableNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "iteration", IOState.OUTPUT, false));

		// TODO Auto-generated constructor stub
	}

	@Override
	public void onGraphReset() {
		iterationIndex = 0;
		breakLoop = false;
	}

	@Override
	public void execute() {
		// TODO Auto-generated method stub
		getAttribute("iteration").setValue(iterationIndex);
		iterationIndex++;
	}

	public boolean canRepeat() {
		return false;
	}

	@Override
	public void reset() {
		// TODO Auto-generated method stub
		super.reset();
		breakLoop = false;
		iterationIndex = 0;
		if (!isScopedReset()) {
			resetDescendants();
		}
	}

	public void resetNoIndex() {
		// TODO Auto-generated method stub
		if (getExecutionRoute() == null) {
			super.reset();
		} else {
			resetSelfScoped();
		}
		breakLoop = false;// super important, probably for nested repeats
		resetDescendants();

	}

	public boolean areDescendantsDone() {
		ArrayList<Node> descendants = getExecutionRouteDescendants();
		for (Node node : descendants) {
			if (node instanceof RepeatableNode) {
				RepeatableNode rnode = (RepeatableNode) node;
				if (rnode.canRepeat() == true || rnode.complete == false) {
					return false;
				}
			} else if (!node.complete) {
				return false;
			}

		}
		
		return true;
	}

	public void resetDescendants() {
		ArrayList<Node> descendants = getExecutionRouteDescendants();
		for (Node node : descendants) {
			if (node != this) {
				node.locked = true;
			}
		}
		try {
			if (getExecutionRoute() == null) {
				resetNodes(descendants);
			} else {
				resetNodesScoped(descendants);
			}
			for (Node node : descendants) {
				if (node != this) {
					node.onGraphReset();
				}
//			if (node instanceof RepeatableNode && node != this) {
//				RepeatableNode rnode = (RepeatableNode) node;
//				rnode.onGraphReset();
//			}
			}
		} finally {
			for (Node node : descendants) {
				if (node != this) {
					node.locked = false;
				}
			}
		}
	}
}
