package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

import java.util.HashMap;
import java.util.Map;

@NodeAliases({ "variable", "state", "store value", "memory" })
public class GlobalNode extends BaseMacroNode {
    {
        nodeDescription = "Reads a value from graph-global storage by key. When data is connected and nonnull/nonblank, stores it under that key first, then outputs the stored value.";
    }


	public GlobalNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "data", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "value", IOState.OUTPUT, true));
	}

	@Override
	public void execute() {
		String key = (String) getAttribute("key").getValue();
		Object data = getAttribute("data").getValue();

		if (key == null || key.trim().isEmpty()) {
			setResult(false, "Key cannot be null or empty");
			return;
		}

		// If data terminal is connected and has valid data, store it
		Attribute dataAttr = getAttribute("data");
		if (dataAttr.getConnected() != null && data != null && data.toString().isBlank() == false) {
			getGraph().globalStorage.put(key, data);
			setResult(true, "Data stored successfully for key: " + key);
		}

		// Always set the output value from storage
		Object storedValue = getGraph().globalStorage.get(key);
		getAttribute("value").setValue(storedValue);
	}

	// Static helper methods for external access if needed
	public void clearGlobalStorage() {
		getGraph().globalStorage.clear();
	}

	public Object getGlobalValue(String key) {
		return getGraph().globalStorage.get(key);
	}

	public void setGlobalValue(String key, Object value) {
		if (key != null && !key.trim().isEmpty() && value != null) {
			getGraph().globalStorage.put(key, value);
		}
	}
}