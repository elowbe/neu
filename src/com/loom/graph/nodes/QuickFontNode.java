package com.loom.graph.nodes;

import java.awt.Font;

import com.jinteractive.main.Fonts;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class QuickFontNode extends Node {
    {
        nodeDescription = "Selects a predefined JInteractive font such as small, normal, bold, italic, large, huge, or caption from fontStyle and outputs its Font object.";
    }


	public QuickFontNode(Graph graph) {
		super(graph);

		// Input attribute for font size and style
		addAttribute(new Attribute(this, String.class, "fontStyle", IOState.INPUT, true));

		// Output attribute for the Font object
		addAttribute(new Attribute(this, Font.class, "fontObject", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String fontStyle = getAttribute("fontStyle").getValue().toString();
		Font font = null;

		switch (fontStyle.toLowerCase()) {
		case "small":
			font = Fonts.FONT_SMALL;
			break;
		case "small bold":
			font = Fonts.FONT_SMALL_BOLD;
			break;
		case "small italic":
			font = Fonts.FONT_SMALL_ITALIC;
			break;
		case "small bold italic":
			font = Fonts.FONT_SMALL_BOLD_ITALIC;
			break;
		case "normal":
			font = Fonts.FONT;
			break;
		case "bold":
			font = Fonts.FONT_BOLD;
			break;
		case "italic":
			font = Fonts.FONT_ITALIC;
			break;
		case "bold italic":
			font = Fonts.FONT_BOLD_ITALIC;
			break;
		case "large":
			font = Fonts.FONT_LARGE;
			break;
		case "huge":
			font = Fonts.FONT_HUGE;
			break;
		case "caption":
			font = Fonts.FONT_CAPTION;
			break;
		default:
			System.err.println("Invalid font style: " + fontStyle);
			font = null;
			break;
		}

		getAttribute("fontObject").setValue(font);
	}
}