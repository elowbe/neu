package com.jinteractive.gui;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class CodeLabelDisplay extends TextDisplay {
	public CodeLabelDisplay(GraphicsPanel panel, Camera camera, String text, Vector2D position) {
		super(panel, camera, "", position, 1, 1);
		setText(text);
		editable = false;
		getBorder("outline").setEnabled(false);
		getBorder("outline").set(0, 0);
		dynamic = true;
		movable = false;
	}
}
