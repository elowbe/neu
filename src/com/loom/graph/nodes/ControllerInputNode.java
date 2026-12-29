package com.loom.graph.nodes;

import com.jinteractive.input.GameInput;
import com.loom.graph.Attribute;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "gamepad", "gamepad input", "controller", "joystick", "gamepad axis", "controller button", "dpad" })
public final class ControllerInputNode extends BaseInputNode {
	public ControllerInputNode(Graph graph) {
		super(graph);
		nodeDescription = "Reads a controller button or analog axis. Use leftX, leftY, rightX, rightY, lt, rt, "
				+ "south/east/west/north (A/B/X/Y), lb, rb, ls, rs, back, guide, start, dpadUp/Down/Left/Right, "
				+ "steering, throttle, brake, clutch or raw axis0, button0, hat0up. Calibrate with axis2[1,-1]."
				+ SIGNAL + USAGE;
		slot(0);
		addAttribute(new Attribute(this, String.class, "control", IOState.INPUT, false, "south"));
		signalOutputs(true);
	}

	@Override protected void sample(GameInput frame) {
		int slot = (int) number("slot", 0);
		setAttributeValue("connected", frame.connected(slot));
		signal(frame, text("control", "south"), slot);
	}
}
