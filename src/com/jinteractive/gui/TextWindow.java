package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class TextWindow extends WindowDisplay{
	public CodeLabelDisplay textDisplay;
	public TextWindow(GraphicsPanel panel, Camera camera, Vector2D position, String title, String text) {
		super(panel, camera, position, title);
		
		
		textDisplay = new CodeLabelDisplay(panel, camera,  text, new Vector2D());
		textDisplay.movable = false;
		textDisplay.selectable = true;
		textDisplay.dynamic = true;
		add(textDisplay);
	}
	
	

	public void scroll(Vector2D mouse, int amount) {
		super.scroll(mouse, amount);
		bounds.position.y += amount * 32;
	}
}
