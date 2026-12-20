package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class ResetGlobalNode extends BaseMacroNode {
    {
        nodeDescription = "Removes a key from graph-global storage and outputs the previous value, reporting successful removal or that no value existed.";
    }


	public ResetGlobalNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "previous-value", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String key = (String) getAttribute("key").getValue();
		if (key == null || key.trim().isEmpty()) {
			setResult(false, "Key cannot be null or empty");
			return;
		}

		Object prior = getGraph().globalStorage.remove(key);
		getAttribute("previous-value").setValue(prior);
		if (prior != null) {
			setResult(true, "Removed value for key: " + key);
		} else {
			setResult(true, "No value existed for key: " + key);
		}
	}
}





















