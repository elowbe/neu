package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.io.File;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class EditTextWindow extends WindowDisplay {
	public TextDisplay textDisplay;
	protected Row closeRow;
	public EditTextWindow(GraphicsPanel panel, Camera camera, Vector2D position, String title) {
		super(panel, camera, position, title);
		getBorder("outline").backgroundColor = new Color(0, 0, 0, 255);
		textDisplay = new JinCodeDisplay(panel, camera, "", new Vector2D(), 25, 8);
		//textDisplay.getBorder().setEnabled(false);
		textDisplay.movable = false;
		textDisplay.selectable = true;
		textDisplay.dynamic = true;
		movable = true;
		EditTextWindow self = this;

		closeRow = new Row(panel, camera, "");
		closeRow.removeBorder("outline");
		add(closeRow);

		Row row = new Row(panel, camera);
		row.add(textDisplay);
		row.spacing = 30;
		add(row);

	}
	public EditTextWindow(GraphicsPanel panel, Camera camera, Vector2D position, File file) {
		this(panel, camera, position, file.getName());
		textDisplay.openTextFile(file);
		
		
	}

	public void draw(Graphics2D g2d) {
		super.draw(g2d);
	}

	@Override
	public void scroll(Vector2D mouse, int amount) {
		super.scroll(mouse, amount);
		bounds.position.y += amount * 32;
	}
}
