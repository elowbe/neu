package com.loom.graph.nodes;

import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.jinteractive.gui.neo.MenuBarDisplay;

public class UiMenuBarNode extends BaseUINode {
    {
        nodeDescription = "Creates a menu-bar container intended as the parent for UiMenuButton nodes, using the supplied UI camera and font.";
    }


	public UiMenuBarNode(Graph graph) {
		super(graph, false);
	}

	@Override
	public void execute() {
		MenuBarDisplay row = new MenuBarDisplay(getGraphicsPanel(), getCamera(), 0);
		getGraph().createdDisplays.add(row);
		if (getFont() != null) {
			row.font = getFont();
		}
		getGraph().createdDisplays.add(row);

		setUIOutput(row);
		super.execute();
	}
}
