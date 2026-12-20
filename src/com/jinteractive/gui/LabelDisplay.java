package com.jinteractive.gui;

import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class LabelDisplay extends InputDisplay {
	public LabelDisplay(GraphicsPanel panel, Camera camera, String text, Vector2D position) {
		super(panel, camera, "", position, 1, 1);
		setText(text);
		editable = false;
		font = Fonts.FONT_BOLD.deriveFont(24f);
		getBorder("outline").setEnabled(false);
		getBorder("outline").set(0, 0);
		dynamic = true;
		movable = false;
	}
}
