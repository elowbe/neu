package com.loom.graph.nodes;

import java.awt.Font;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.PasswordDisplay;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoNumberInputDisplay;

public class UiNumberInput extends BaseUINode {
    {
        nodeDescription = "Creates a numeric entry field with a label and column count, or a password-style input when secret=true; initializes and publishes values through the shared UI interface.";
    }


	public UiNumberInput(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "length", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "secret", IOState.INPUT, false));

		getAttribute("length").setValue(25);
	}

	@Override
	public void execute() {
		Boolean secret = getAttribute("secret").getValue() instanceof Boolean
				? (Boolean) getAttribute("secret").getValue()
				: false;
		Display input;
		if (secret == false) {
			String label = getAttribute("label").getValue() != null ? getAttribute("label").getValue().toString() : "";
			int columns = ((Number) getAttribute("length").getValue()).intValue();
			Font font = getAttributeValueAs("font", Font.class);
			NeoNumberInputDisplay neo = new NeoNumberInputDisplay(getGraphicsPanel(), label, columns, font);
			getGraph().createdDisplays.add(neo);
			input = neo;
		} else {
			PasswordDisplay pwd = new PasswordDisplay(getGraphicsPanel(), getCamera(), getAttribute("label").getValue().toString(),
					new Vector2D(), ((Number) getAttribute("length").getValue()).intValue(), 1);
			getGraph().createdDisplays.add(pwd);
			pwd.dynamic = true;
			pwd.autoWrap = true;
			pwd.getBorder().drawBackground = false;
			input = pwd;
		}
		setUIOutput(input);

		super.execute();
	}
}
