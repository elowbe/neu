package com.loom.graph.nodes;

import com.jinteractive.input.Controller;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.NodeAliases;

@NodeAliases({ "gamepad rumble", "vibration", "haptics" })
public final class ControllerRumbleNode extends Node {
	private boolean held;

	public ControllerRumbleNode(Graph graph) {
		super(graph);
		category = "Input";
		nodeDescription = "Sends one vibration to InputDevices.device when trigger goes from false to true. "
				+ "Low and high motor strengths are 0..1. Duration is capped at 5000 ms. "
				+ "Returns false for disconnected, simulated or unsupported devices.";
		addAttribute(new Attribute(this, Object.class, "device", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "trigger", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "low", IOState.INPUT, false, .3));
		addAttribute(new Attribute(this, Number.class, "high", IOState.INPUT, false, .5));
		addAttribute(new Attribute(this, Integer.class, "ms", IOState.INPUT, false, 150));
		addAttribute(new Attribute(this, Boolean.class, "sent", IOState.OUTPUT, false));
	}

	@Override public void onGraphReset() { held = false; }

	@Override public void execute() {
		boolean pressed = Boolean.TRUE.equals(getAttribute("trigger").getValue());
		if (pressed && held) return;
		held = pressed;
		if (!pressed) {
			setAttributeValue("sent", false);
			return;
		}
		Number low = getAttributeValueAs("low", Number.class), high = getAttributeValueAs("high", Number.class);
		Integer ms = getAttributeValueAs("ms", Integer.class);
		Object device = getAttribute("device").getValue();
		setAttributeValue("sent", device instanceof Controller pad &&
				pad.rumble(low == null ? .3 : low.doubleValue(), high == null ? .5 : high.doubleValue(), ms == null ? 150 : ms));
	}
}
