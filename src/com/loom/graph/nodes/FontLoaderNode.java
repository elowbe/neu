package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

public class FontLoaderNode extends Node {
    {
        nodeDescription = "Loads a named installed font at the requested size, or tries path/to/fonts/<fontName>.ttf when no installed font matches, and returns a java.awt.Font.";
    }


	public FontLoaderNode(Graph graph) {
		super(graph);
		Attribute fontName = new Attribute(this, String.class, "fontName", IOState.INPUT, true);
		fontName.setValue("Space Mono Regular");
		addAttribute(fontName);
		Attribute fontSize = new Attribute(this, Integer.class, "fontSize", IOState.INPUT, true);
		fontSize.setValue(14);
		addAttribute(fontSize);
		addAttribute(new Attribute(this, Font.class, "fontObject", IOState.OUTPUT, false));
	}

	public void execute() {
		String fontName = getAttribute("fontName").getValue().toString();
		float fontSize = ((Number) getAttribute("fontSize").getValue()).floatValue();
		Font font = getSystemFont(fontName, fontSize);

		if (font == null) {
			// Font not found in system, try to load from file
			try {
				File fontFile = new File("path/to/fonts/" + fontName + ".ttf");
				font = Font.createFont(Font.TRUETYPE_FONT, new FileInputStream(fontFile)).deriveFont(fontSize);
			} catch (Exception e) {
				getAttribute("fontObject").setValue(null);
				System.err.println("Error loading font from file: " + e.getMessage());
				return;
			}
		}

		getAttribute("fontObject").setValue(font);
	}

	private Font getSystemFont(String name, float size) {
		Font[] fonts = GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts();
		for (Font f : fonts) {
			if (f.getName().equalsIgnoreCase(name)) {
				return f.deriveFont(size); // Apply the provided size directly
			}
		}
		return null;
	}
}
