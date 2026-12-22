package com.loom.graph.nodes;

import com.jinteractive.input.Controller;
import com.jinteractive.input.GameInput;
import com.jinteractive.input.WheelFeedback;
import com.loom.graph.Attribute;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "force feedback", "wheel force feedback", "FFB", "steering torque", "Logitech TRUEFORCE", "TRUEFORCE" })
public final class WheelFeedbackNode extends BaseInputNode {
	private int previousSlot, armedId;

	public WheelFeedbackNode(Graph graph) {
		super(graph);
		nodeDescription = "Drives the selected steering motor when engage is true. Off by default. "
				+ "Connect engage to the game's driving state and feedback setting. Use one positive slot and one writer per wheel. "
				+ "Torque -1..1, spring and damper 0..1, gain 0..0.5 (start low), invert reverses the force. "
				+ "Set trueForce only for a matching Logitech USB interface. Frequency is Hz, vibration and road "
				+ "are 0..1. Check mode and status for actual output. Set engage to false before changing devices."
				+ USAGE;
		slot(1);
		addAttribute(new Attribute(this, Boolean.class, "engage", IOState.INPUT, false, false));
		for (String control : new String[] { "torque", "spring", "damper", "vibration", "road" })
			addAttribute(new Attribute(this, Number.class, control, IOState.INPUT, false, 0));
		addAttribute(new Attribute(this, Number.class, "gain", IOState.INPUT, false, .15));
		addAttribute(new Attribute(this, Boolean.class, "invert", IOState.INPUT, false, false));
		addAttribute(new Attribute(this, Boolean.class, "trueForce", IOState.INPUT, false, false));
		addAttribute(new Attribute(this, Number.class, "frequency", IOState.INPUT, false, 80));
		output("canForceFeedback", Boolean.class);
		output("canTrueForce", Boolean.class);
		output("accepted", Boolean.class);
		output("mode", String.class);
		output("status", String.class);
	}

	@Override protected void sample(GameInput frame) {
		int slot = (int) number("slot", 1);
		if (slot < 1) throw new IllegalArgumentException("Wheel feedback requires a positive slot.");
		Controller device = frame.controller(slot);
		boolean wheel = device.type().equals("wheel");
		boolean engage = Boolean.parseBoolean(text("engage", "false")) && getGraph().isRunning
				&& Boolean.parseBoolean(text("live", "true"));
		boolean accepted = false;
		String status = device.feedbackError();
		if (previousSlot != 0 && previousSlot != slot) frame.stopWheelFeedback(previousSlot);
		previousSlot = slot;
		if (!engage) {
			armedId = 0;
			frame.stopWheelFeedback(slot);
		} else if (armedId != 0 && (!wheel || device.id() != armedId)) {
			armedId = -1;
			status = "Wheel changed or lost focus. Switch engage off and back on.";
		} else if (!wheel) {
			status = "No focused wheel in slot " + slot + ".";
		} else {
			WheelFeedback settings = new WheelFeedback(number("torque", 0), number("spring", 0),
					number("damper", 0), number("gain", .15), Boolean.parseBoolean(text("invert", "false")),
					Boolean.parseBoolean(text("trueForce", "false")), number("frequency", 80),
					number("vibration", 0), number("road", 0));
			if (settings.trueForce() ? device.canTrueForce() : device.canForceFeedback()) {
				armedId = device.id();
				accepted = frame.wheelFeedback(slot, settings);
				if (!accepted && status.isEmpty()) status = "No demand, output blocked or wheel already in use.";
			} else {
				frame.stopWheelFeedback(slot);
				status = settings.trueForce() ? "No matching Logitech TRUEFORCE interface." : "No steering force support for this wheel.";
			}
		}
		setAttributeValue("connected", wheel);
		setAttributeValue("canForceFeedback", device.canForceFeedback());
		setAttributeValue("canTrueForce", device.canTrueForce());
		setAttributeValue("accepted", accepted);
		setAttributeValue("mode", device.feedbackMode());
		setAttributeValue("status", status);
	}

	@Override public void onGraphReset() {
		super.onGraphReset();
		previousSlot = armedId = 0;
	}
}
