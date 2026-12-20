package com.loom.graph.nodes;

import java.awt.Color;

import com.loom.gui.LoomUiTheme;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoLabelDisplay;

public class UiLabelNode extends BaseUINode {
    {
        nodeDescription = "Creates a text label whose content comes from default-value or subsequent value updates, with length/wrapping limits, width, alignment, and foreground/background colors.";
    }


	public UiLabelNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, Number.class, "max-length", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "wrap-chars", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false)); // Fixed width in pixels (0 = auto)
		addAttribute(new Attribute(this, String.class, "alignment", IOState.INPUT, false)); // "left", "center", "right"
		addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "backgroundColor", IOState.INPUT, false));
	}

	@Override
	public void execute() {
		// Get max-length and wrap-chars with safe defaults
		Number maxLengthValue = getAttributeValueAs("max-length", Number.class);
		Number wrapCharsValue = getAttributeValueAs("wrap-chars", Number.class);
		int maxLength = maxLengthValue != null ? maxLengthValue.intValue() : 0;
		int wrapChars = wrapCharsValue != null ? wrapCharsValue.intValue() : 0;
		
		// Get width and alignment
		Number widthValue = getAttributeValueAs("width", Number.class);
		int width = widthValue != null ? widthValue.intValue() : 0;
		
		String alignmentValue = getAttributeValueAs("alignment", String.class);
		String alignment = alignmentValue != null ? alignmentValue : "left";
		
		NeoLabelDisplay label = new NeoLabelDisplay(getCamera(), getFont(), "",
				maxLength, wrapChars, width, alignment);
		
		Color color = getAttributeValueAs("color", Color.class);
		Color backgroundColor = getAttributeValueAs("backgroundColor", Color.class);

		if (color != null) {
			label.color = color;
		} else {
			label.color = LoomUiTheme.TEXT;
		}
		
		if (backgroundColor != null) {
			label.backgroundColor = backgroundColor;
		} else {
			label.backgroundColor = LoomUiTheme.BACKGROUND;
		}
		
		setUIOutput(label);

		getGraph().createdDisplays.add(label);
		super.execute();
	}
}
