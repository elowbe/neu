package com.loom.graph.nodes;

import com.jinteractive.gui.Row;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class UiRowNode extends BaseUINode {
    {
        nodeDescription = "Creates a horizontal UI layout container with child spacing, minimum/maximum widths, and left/center/right alignment.";
    }


	public UiRowNode(Graph graph) {
		super(graph, false);
		// Add the spacing attribute
		addAttribute(new Attribute(this, Double.class, "spacing", IOState.INPUT, false, 5));
		addAttribute(new Attribute(this, Number.class, "min-width", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "max-width", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "alignment", IOState.INPUT, false, "left"));

		getAttribute("min-width").setValue(-1);
		getAttribute("max-width").setValue(-1);
	}

	@Override
	public void execute() {
		Number maxw = getAttribute("max-width").getValue() instanceof Number
				? (Number) getAttribute("max-width").getValue()
				: null;
		Number minw = getAttribute("min-width").getValue() instanceof Number
				? (Number) getAttribute("min-width").getValue()
				: null;
		
		// Get the spacing value from the attribute
		float spacing = 5;
		if(getAttribute("spacing").getValue() != null) {
			spacing = getAttributeValueAs("spacing", Float.class);
		}
		
		// Get the alignment value from the attribute
		String alignment = "left";
		if(getAttribute("alignment").getValue() != null) {
			alignment = getAttributeValueAs("alignment", String.class).toLowerCase();
		}
		
		// Create a new Row with the specified spacing
		Row row = new Row(getGraphicsPanel(), getCamera());
		row.setMinWidth(minw.floatValue());
		row.setMaxWidth(maxw.floatValue());
		row.spacing = spacing;
		
		// Apply alignment
		switch(alignment) {
			case "center":
				row.alignCenter();
				break;
			case "right":
				row.alignRight();
				break;
			case "left":
			default:
				row.alignLeft();
				break;
		}
		
		getGraph().createdDisplays.add(row);

		if (getFont() != null) {
			row.font = getFont();
		}

		setUIOutput(row);
		super.execute();
	}
}