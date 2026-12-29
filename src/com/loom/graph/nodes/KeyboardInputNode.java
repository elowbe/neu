package com.loom.graph.nodes;

import com.jinteractive.input.GameInput;
import com.loom.graph.Attribute;
import com.loom.graph.BaseInputNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "keyboard", "key down", "key pressed", "keyboard axis", "key released" })
public final class KeyboardInputNode extends BaseInputNode {
	public KeyboardInputNode(Graph graph) {
		super(graph);
		nodeDescription = "Reads a keyboard key (SPACE, W, LEFT, VK_SHIFT). Down is held, pressed and released pulse "
				+ "once per transition. For a signed axis set negativeKey=A and key=D. Both held cancel." + USAGE;
		addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, false, "SPACE"));
		addAttribute(new Attribute(this, String.class, "negativeKey", IOState.INPUT, false, ""));
		signalOutputs(false);
	}

	@Override protected void sample(GameInput frame) {
		String negative = text("negativeKey", "");
		String binding = "key:" + text("key", "SPACE") + (negative.isEmpty() ? "" : "|-key:" + negative);
		signal(frame, binding, 0);
	}
}
