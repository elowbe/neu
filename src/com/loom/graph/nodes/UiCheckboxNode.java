package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoToggleButtonDisplay;

public class UiCheckboxNode extends BaseUINode {
    {
        nodeDescription = "Creates a labeled Boolean toggle initialized from default-value and continuously publishes its current value while the graph runs.";
    }


	public UiCheckboxNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "default-value", IOState.INPUT, false));
	}

	@Override
	public void execute() {
		String label = getAttributeValueAs("label", String.class);
		Boolean defaultValue = getAttributeValueAs("default-value", Boolean.class);
		
		NeoToggleButtonDisplay checkbox = new NeoToggleButtonDisplay(getCamera().graphicsPanel, label);
		getGraph().createdDisplays.add(checkbox);
		
		if (defaultValue != null) {
			checkbox.setValue(defaultValue);
		}
		
		setUIOutput(checkbox);
		super.execute();
	}
}
