package com.jinteractive.gui;

import java.awt.Color;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class TextInputPrompt extends WindowDisplay {

	InputDisplay input;
	ButtonDisplay confirm;

	public TextInputPrompt(GraphicsPanel panel, Camera camera, String title, String question) {
		super(panel, camera, new Vector2D(), title);

		TextInputPrompt me = this;
		input = new InputDisplay(panel, camera, question, new Vector2D(), Math.max(question.length() + 5, 20), 1) {
			@Override
			public void newLine() {
				me.action(input.getText());
				me.destroy();
			}
		};
		confirm = new ButtonDisplay(panel, camera, "confirm", new Color(75, 75, 75), camera) {
			public void action() {
				me.action(input.getText());
				me.destroy();
			}

		};

		Row row = new Row(panel, camera);
		row.add(input);
		add(row);

		row = new Row(panel, camera);
		row.add(confirm);
		add(row);
		input.takeFocus();

	}

	public void action(String response) {

	}

}
