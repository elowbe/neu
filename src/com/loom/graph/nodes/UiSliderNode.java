package com.loom.graph.nodes;

import java.awt.Color;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.SliderDisplay;
import com.jinteractive.gui.neo.NeoTheme;
import com.loom.gui.LoomUiTheme;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class UiSliderNode extends BaseUINode {
    {
        nodeDescription = "Creates a numeric slider with label, bounds, default value, width, and indicator color and publishes the current slider value.";
    }


	private static final int CONTROL_HEIGHT = NeoTheme.CONTROL_HEIGHT;

	public UiSliderNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "min", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "max", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "default", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, false));

		setAttributeValue("min", 0);
		setAttributeValue("max", 1);
		setAttributeValue("default", 0.5);
		setAttributeValue("width", 250);
	}

	@Override
	public void execute() {
		
		Number min = getAttributeValueAs("min", Number.class);
		Number max = getAttributeValueAs("max", Number.class);
		Number defaultNum = getAttributeValueAs("default", Number.class);
		Number width = getAttributeValueAs("width", Number.class);
		String label = getAttributeValueAs("label", String.class);

		SliderDisplay slider = new SliderDisplay(getGraphicsPanel(), getCamera(), new Box(0, 0, width.floatValue(), CONTROL_HEIGHT),
				(float) (min.doubleValue() + .5f * (max.doubleValue() - min.doubleValue())));
		getGraph().createdDisplays.add(slider);
		
		Color color = getAttributeValueAs("color", Color.class);
		if (color != null) {
			slider.indicatorColor = color;
		} else {
			slider.indicatorColor = LoomUiTheme.ACCENT;
		}
		slider.background = LoomUiTheme.BACKGROUND;
		slider.borderColor = LoomUiTheme.BORDER;
		slider.title = label;
		slider.max = max.doubleValue();
		slider.min = min.doubleValue();
		slider.setValue(defaultNum.doubleValue());
		setUIOutput(slider);

		super.execute();
	}
}
