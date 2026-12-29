package com.loom.graph.nodes;

import com.jinteractive.input.GameInput;
import com.loom.graph.Attribute;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "steering wheel", "Logitech", "racing pedals", "accelerator", "throttle", "brake", "clutch" })
public final class WheelInputNode extends BaseInputNode {
	public WheelInputNode(Graph graph) {
		super(graph);
		nodeDescription = "Reads signed steering (-1 left, +1 right) and independent 0..1 throttle, brake and clutch. "
				+ "Includes Logitech wheel defaults. Slot 0 accepts all. Set pedalSlot for a separate pedal unit. "
				+ "Override bindings using InputDevices raw readings, e.g. axis2[1,-1] for an inverted pedal "
				+ "or axis1[0,-1] and axis1[0,1] to split combined pedals. Add |leftX, |rt, |lt or |key:W for fallback."
				+ USAGE;
		slot(0);
		addAttribute(new Attribute(this, Integer.class, "pedalSlot", IOState.INPUT, false, 0));
		addAttribute(new Attribute(this, Number.class, "deadzone", IOState.INPUT, false, -1));
		for (String name : CONTROLS) {
			addAttribute(new Attribute(this, String.class, name + "Binding", IOState.INPUT, false, name));
			output(name, Number.class);
		}
	}

	private static final String[] CONTROLS = { "steering", "throttle", "brake", "clutch" };

	@Override protected void sample(GameInput frame) {
		int slot = (int) number("slot", 0), pedals = (int) number("pedalSlot", 0);
		setAttributeValue("connected", frame.connected(slot));
		for (String name : CONTROLS) {
			boolean steering = name.equals("steering");
			double value = frame.axis(text(name + "Binding", name), steering || pedals == 0 ? slot : pedals,
					number("deadzone", -1));
			setAttributeValue(name, steering ? value : Math.max(0, value));
		}
	}
}
