package com.loom.graph.nodes;

import java.awt.Color;

import com.loom.gui.LoomUiTheme;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoHorizontalLineDisplay;

public class UiHorizontalLineNode extends BaseUINode {
    {
        nodeDescription = "Creates a horizontal UI separator of the requested length, color, and stroke thickness.";
    }


	public UiHorizontalLineNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, Number.class, "length", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "thickness", IOState.INPUT, false));
		
		// Set default values
		getAttribute("length").setValue(100);
		getAttribute("color").setValue(LoomUiTheme.BORDER);
		getAttribute("thickness").setValue(2);
	}

	@Override
	public void execute() {
		// Get attribute values
		Number length = getAttributeValueAs("length", Number.class);
		Color color = getAttributeValueAs("color", Color.class);
		Number thickness = getAttributeValueAs("thickness", Number.class);
		
		// Use defaults if null
		int lineLength = (length != null) ? length.intValue() : 100;
		Color lineColor = (color != null) ? color : LoomUiTheme.BORDER;
		float lineThickness = (thickness != null) ? thickness.floatValue() : 2.0f;
		
		// Create horizontal line display
		NeoHorizontalLineDisplay lineDisplay = new NeoHorizontalLineDisplay(
			getCamera(), 
			lineLength, 
			lineColor,
			lineThickness
		);
		
		// Add to graph and set as output
		getGraph().createdDisplays.add(lineDisplay);
		setUIOutput(lineDisplay);
		
		super.execute();
	}
}

















