package com.loom.graph.nodes;

import com.jinteractive.input.GameInput;
import com.loom.graph.Attribute;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "action binding", "input axis", "digital input", "analog input", "remap", "keyboard gamepad" })
public final class InputActionNode extends BaseInputNode {
	public InputActionNode(Graph graph) {
		super(graph);
		nodeDescription = "Binds one action to keyboard and controller alternatives, switching immediately. "
				+ "Use key:SPACE|south to jump or -key:A|key:D|-dpadLeft|dpadRight|leftX|steering to turn. "
				+ "Use | for alternatives and - to invert. Strongest values per direction combine. "
				+ "Bind keys explicitly for each player. activeDevice and activeSlot track the last intentional input."
				+ SIGNAL + USAGE;
		slot(0);
		addAttribute(new Attribute(this, String.class, "binding", IOState.INPUT, false, "key:SPACE|south"));
		signalOutputs(true);
	}

	@Override protected void sample(GameInput frame) {
		int slot = (int) number("slot", 0);
		setAttributeValue("connected", frame.connected(slot));
		signal(frame, text("binding", "key:SPACE|south"), slot);
	}
}
