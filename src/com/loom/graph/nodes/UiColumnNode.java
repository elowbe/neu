package com.loom.graph.nodes;

import java.util.Map;

import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;

public class UiColumnNode extends BaseUINode {
    {
        nodeDescription = "Creates a vertical scrollable UI container with child spacing (default 16) and optional minimum/maximum heights; enables clipping when a positive maximum height is set.";
    }


	/** Column adds half of this below every child, so unset columns get an 8px gap between controls. */
	private static final float DEFAULT_SPACING = 16;

	public UiColumnNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "min-height", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "max-height", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "spacing", IOState.INPUT, true));

		setAttributeValue("min-height", -1);
		setAttributeValue("max-height", -1);
	}

	@Override
	public void execute() {
		Number maxHeight = getAttributeValueAs("max-height", Number.class);
		Number minHeight = getAttributeValueAs("min-height", Number.class);
		Float spacing = getAttributeValueAs("spacing", Float.class);
		
		Column col = new Column(getGraphicsPanel(), getCamera());
		col.spacing = spacing != null ? spacing : DEFAULT_SPACING;
		col.maximumHeight = maxHeight != null ? maxHeight.floatValue() : -1;
		col.minimumHeight = minHeight != null ? minHeight.floatValue() : -1;
		col.clipBounds = col.maximumHeight > 0; // fix for nested columns breaking clip
		getGraph().createdDisplays.add(col);
		col.scrollable = true;
		
		if (getFont() != null) {
			col.font = getFont();
		}
		
		setUIOutput(col);
		super.execute();
	}
}
