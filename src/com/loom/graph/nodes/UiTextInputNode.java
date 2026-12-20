package com.loom.graph.nodes;

import java.awt.Font;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.ExpandableCodeEditorDisplay;
@Deprecated
public class UiTextInputNode extends BaseUINode {
    {
        nodeDescription = "Legacy single-line expandable text editor with label, character length, and optional obscured display; initializes from default-value and publishes current text.";
    }


	public UiTextInputNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "length", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "obscured", IOState.INPUT, false));

		getAttribute("length").setValue(25);
        getAttribute("obscured").setValue(false);
	}

	@Override
	public void execute() {

		String label = getAttributeValueAs("label", String.class);
		int length = getAttributeValueAs("length", Integer.class);
        boolean obscured = getAttributeValueAs("obscured", Boolean.class);
        // Use ExpandableCodeEditorDisplay with single-row compact view
		ExpandableCodeEditorDisplay input = new ExpandableCodeEditorDisplay(
                getCamera().graphicsPanel,
                label,
                length, // columns
                1,      // rows
                getFont(),
                1,      // compactRows (collapsed height)
                true    // animateExpansion
        );

        input.setObscured(obscured);
		
		

		setUIOutput(input);
		getGraph().createdDisplays.add(input);

		super.execute();

	}
}
