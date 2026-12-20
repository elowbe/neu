package com.loom.graph.nodes;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.gui.SliderDisplay;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoTrackpadDisplay;

public class UiTrackpadNode extends BaseUINode {
    {
        nodeDescription = "Creates a two-axis trackpad with configurable size and initial X/Y coordinates clamped to -1..1, publishing the interactive value.";
    }


	public UiTrackpadNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "default x", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "default y", IOState.INPUT, false));

		getAttribute("width").setValue(256);
		getAttribute("height").setValue(256);
		

	}

	@Override
	public void execute() {
		Number width = getAttributeValueAs("width", Number.class);
		Number height = getAttributeValueAs("height", Number.class);
		Number defaultX = getAttributeValueAs("default x", Number.class);
		Number defaultY = getAttributeValueAs("default y", Number.class);

		NeoTrackpadDisplay trackpad = new NeoTrackpadDisplay(getCamera(), getFont(), "", width.doubleValue(), height.doubleValue());
		
		if(defaultX != null) {
			trackpad.cursorX = Math.min(1, Math.max(-1, defaultX.doubleValue()));
		}
		if(defaultY != null) {
			trackpad.cursorY = Math.min(1, Math.max(-1, defaultY.doubleValue()));
		}
		getGraph().createdDisplays.add(trackpad);
		setUIOutput(trackpad);

		super.execute();

	}
}
