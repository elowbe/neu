package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;

import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class MessageDisplay extends WindowDisplay {
	Row buttonRow;
	public CodeLabelDisplay textDisplay;
	public String title;

	public MessageDisplay(GraphicsPanel panel, Camera camera, Vector2D position, String title, String text,
			Color borderColor) {
		super(panel, camera, position, title);
		getBorder().color = borderColor;
		getBorder().thickness = 2;
		getBorder().backgroundColor = new Color(0, 0, 0, 255);
		textDisplay = new CodeLabelDisplay(panel, camera, text, new Vector2D());
		textDisplay.movable = false;
		textDisplay.selectable = true;
		textDisplay.dynamic = true;
		movable = true;
		Row row = new Row(panel, camera);
		row.getBorder("outline").set(0, 0);
		row.add(textDisplay);
		row.spacing = 0;
		add(row);
		spacing = 0;
		movable = false;
		textDisplay.setLangDef(LanguageDefinition.getLanguage("plain text"));
		this.title = title;

	}

	private float time = 2;

	public void think(Float delta) {
		super.think(delta);
		time += delta;
		if (time > .5f + Math.random()) {
		
			time = 0;
		}
	}

	public void addButton(String text, Callback callback, Color color) {
		if (buttonRow == null) {
			add(buttonRow = new Row(graphicsPanel, getCamera()));
			buttonRow.getBorder("outline").set(0, -50);
			buttonRow.spacing = -0;

		}
		ButtonDisplay newChild = new ButtonDisplay(graphicsPanel, getCamera(), text, color, new Vector2D());
		newChild.callback = callback;
		buttonRow.add(newChild);

	}

	public void setText(String text) {
		textDisplay.setText(text);
	}

}
