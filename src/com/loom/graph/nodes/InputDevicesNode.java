package com.loom.graph.nodes;

import com.jinteractive.input.Controller;
import com.jinteractive.input.GameInput;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.NodeAliases;

@NodeAliases({ "list controllers", "controller info", "gamepad tester", "input devices", "joystick calibration" })
public final class InputDevicesNode extends BaseInputNode {
	public InputDevicesNode(Graph graph) {
		super(graph);
		nodeDescription = "Lists connected controllers, each with a stable one-based slot until unplugged. "
				+ "Inspect a slot's name, type, vendor/product IDs, axes, pressed buttons and hats to map raw devices. "
				+ "Use slot 0 to follow the active controller (first connected on keyboard). "
				+ "WheelFeedback needs a fixed slot. Check canForceFeedback for steering, canTrueForce for "
				+ "Logitech USB and feedbackMode and feedbackError for the current driver state." + USAGE;
		slot(1);
		output("count", Integer.class);
		output("controllers", Object.class);
		output("device", Object.class);
		output("name", String.class);
		output("type", String.class);
		output("vendor", Integer.class);
		output("product", Integer.class);
		output("axisCount", Integer.class);
		output("buttonCount", Integer.class);
		output("hatCount", Integer.class);
		output("axes", Object.class);
		output("buttons", Object.class);
		output("canRumble", Boolean.class);
		output("canForceFeedback", Boolean.class);
		output("canTrueForce", Boolean.class);
		output("feedbackMode", String.class);
		output("feedbackError", String.class);
	}

	@Override protected void sample(GameInput frame) {
		int slot = (int) number("slot", 1);
		if (slot < 0) throw new IllegalArgumentException("Choose slot 0 or a positive controller slot.");
		if (slot == 0 && !frame.getControllers().isEmpty())
			slot = frame.getActiveSlot() == 0 ? frame.getControllers().getFirst().slot() : frame.getActiveSlot();
		Controller pad = frame.controller(slot);
		setAttributeValue("count", frame.getControllers().size());
		setAttributeValue("controllers", frame.getControllers());
		setAttributeValue("connected", pad.connected());
		setAttributeValue("device", pad);
		setAttributeValue("name", pad.name());
		setAttributeValue("type", pad.type());
		setAttributeValue("vendor", pad.vendor());
		setAttributeValue("product", pad.product());
		setAttributeValue("axisCount", pad.axisCount());
		setAttributeValue("buttonCount", pad.buttonCount());
		setAttributeValue("hatCount", pad.hatCount());
		setAttributeValue("axes", pad.axes());
		setAttributeValue("buttons", pad.buttons());
		setAttributeValue("canRumble", pad.canRumble());
		setAttributeValue("canForceFeedback", pad.canForceFeedback());
		setAttributeValue("canTrueForce", pad.canTrueForce());
		setAttributeValue("feedbackMode", pad.feedbackMode());
		setAttributeValue("feedbackError", pad.feedbackError());
	}
}
