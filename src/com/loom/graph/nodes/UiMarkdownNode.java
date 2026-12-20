package com.loom.graph.nodes;

import java.awt.Font;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.CodeEditorDisplay;
import com.jinteractive.gui.neo.MarkdownDisplay;
@Deprecated
public class UiMarkdownNode extends BaseUINode {
    {
        nodeDescription = "Legacy UI node that creates a MarkdownDisplay with a label and width limits, initializes content from default-value, and exposes its current value.";
    }


	public UiMarkdownNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));

		addAttribute(new Attribute(this, Number.class, "min-width", IOState.INPUT, false));

		addAttribute(new Attribute(this, Number.class, "max-width", IOState.INPUT, false));

		getAttribute("max-width").setValue(900);
	}

	@Override
	public void execute() {
		Font font = getAttributeValueAs("font", Font.class);
		int maxWidth = getAttributeValueAs("max-width", Integer.class);
		int minWidth = getAttributeValueAs("min-width", Integer.class);

		String label = getAttributeValueAs("label", String.class);

		MarkdownDisplay editor = new MarkdownDisplay(getCamera().graphicsPanel, label, minWidth, maxWidth, font);

		setUIOutput(editor);

		getGraph().createdDisplays.add(editor);
		super.execute();

	}
}
