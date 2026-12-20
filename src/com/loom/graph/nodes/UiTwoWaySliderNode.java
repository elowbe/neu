package com.loom.graph.nodes;

import java.awt.Color;

import com.jinteractive.gui.Box;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.TwoWaySliderDisplay;

public class UiTwoWaySliderNode extends BaseUINode {
    {
        nodeDescription = "Creates a numeric range slider with two handles, bounds, minimum gap, default start/end, and colors; publishes the selected range plus separate start and end outputs.";
    }


	public UiTwoWaySliderNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "min", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "max", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "default start", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "default end", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "min gap", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "handle color", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "start", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "end", IOState.OUTPUT, false));

		getAttribute("min").setValue(0);
		getAttribute("max").setValue(1);
		getAttribute("default start").setValue(0.25);
		getAttribute("default end").setValue(0.75);
		getAttribute("min gap").setValue(0);
		getAttribute("width").setValue(250);
		getAttribute("height").setValue(54);
	}

	@Override
	public void execute() {
		Number min = getNumberAttribute("min", 0);
		Number max = getNumberAttribute("max", 1);
		Number defaultStart = getNumberAttribute("default start", 0.25);
		Number defaultEnd = getNumberAttribute("default end", 0.75);
		Number minGap = getNumberAttribute("min gap", 0);
		Number width = getNumberAttribute("width", 250);
		Number height = getNumberAttribute("height", 54);
		String label = getAttributeValueAs("label", String.class);

		TwoWaySliderDisplay slider = new TwoWaySliderDisplay(getGraphicsPanel(), getCamera(),
				new Box(0, 0, Math.max(80, width.floatValue()), Math.max(36, height.floatValue())));
		slider.setLabel(label);
		slider.setRangeBounds(min.doubleValue(), max.doubleValue());
		slider.setMinimumGap(minGap.doubleValue());
		slider.setRange(defaultStart.doubleValue(), defaultEnd.doubleValue());

		Color color = getAttributeValueAs("color", Color.class);
		if (color != null) {
			slider.setSelectionColor(color);
		}
		Color handleColor = getAttributeValueAs("handle color", Color.class);
		if (handleColor != null) {
			slider.setHandleColor(handleColor);
		}

		slider.setOnRangeChanged(this::pushOutputs);
		pushOutputs(slider.getRange());

		getGraph().createdDisplays.add(slider);
		setUIOutput(slider);
		super.execute();
	}

	private void pushOutputs(TwoWaySliderDisplay.RangeValue range) {
		getAttribute("start").setValue(range.start);
		getAttribute("end").setValue(range.end);
	}

	private Number getNumberAttribute(String name, Number defaultValue) {
		Object value = getAttribute(name).getValue();
		if (value instanceof Number) {
			return (Number) value;
		}
		return defaultValue;
	}
}
