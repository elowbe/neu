package com.jinteractive.gui;

import java.awt.Color;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class PasswordInputPrompt extends WindowDisplay {

	PasswordDisplay input;
	ButtonDisplay confirm;

	public PasswordInputPrompt(GraphicsPanel panel, Camera camera, String title, String question) {
		super(panel, camera, new Vector2D(), title);

		PasswordInputPrompt me = this;
		input = new PasswordDisplay(panel, camera, question, new Vector2D(), Math.max(question.length() + 5, 20), 1) {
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
	
	@Override
	public void think(Float delta) {
		super.think(delta);
		bounds.position.x = -bounds.getWidth()/2;
		bounds.position.y = -bounds.getHeight()/2;
	}

	public void action(String response) {

	}

}
