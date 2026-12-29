package com.loom.graph.nodes;

import com.jinteractive.input.GameInput;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "joystick vector", "thumbstick", "movement", "WASD", "2D axis" })
public final class InputVectorNode extends BaseInputNode {
	private static final String X = "-key:A|key:D|-dpadLeft|dpadRight|leftX";
	private static final String Y = "-key:W|key:S|-dpadUp|dpadDown|leftY";

	public InputVectorNode(Graph graph) {
		super(graph);
		nodeDescription = "Combines two InputAction bindings into x and y with a radial deadzone. Right and down "
				+ "are positive. Length is capped at 1 so diagonals have the same speed. Slot 0 combines controllers."
				+ USAGE;
		slot(0);
		addAttribute(new Attribute(this, String.class, "horizontal", IOState.INPUT, false, X));
		addAttribute(new Attribute(this, String.class, "vertical", IOState.INPUT, false, Y));
		addAttribute(new Attribute(this, Number.class, "deadzone", IOState.INPUT, false, .15));
		output("x", Number.class);
		output("y", Number.class);
		output("length", Number.class);
	}

	@Override protected void sample(GameInput frame) {
		int slot = (int) number("slot", 0);
		Vector2D vector = frame.vector(text("horizontal", X), text("vertical", Y), slot, number("deadzone", .15));
		setAttributeValue("connected", frame.connected(slot));
		setAttributeValue("x", vector.x);
		setAttributeValue("y", vector.y);
		setAttributeValue("length", Math.min(1, Math.hypot(vector.x, vector.y)));
	}
}
