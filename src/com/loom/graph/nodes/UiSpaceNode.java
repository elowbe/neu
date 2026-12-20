package com.loom.graph.nodes;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.SpaceDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class UiSpaceNode extends BaseUINode {
    {
        nodeDescription = "Creates an empty square UI spacer with width and height equal to space, for separating layout content.";
    }


	public UiSpaceNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, Number.class, "space", IOState.INPUT, false));

	}

	@Override
	public void execute() {
		try {
			Number spaceNum = getAttribute("space").getValue() instanceof Number
					? (Number) getAttribute("space").getValue()
					: null;

			SpaceDisplay space = new SpaceDisplay(getGraphicsPanel(), getCamera(),
					new Box(0, 0, spaceNum.intValue(), spaceNum.intValue()));
			getGraph().createdDisplays.add(space);

			setUIOutput(space);
			super.execute();
		} catch (Exception e) {
			e.printStackTrace();
		}

	}

}
