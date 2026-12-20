package com.jinteractive.gui;

import java.awt.Color;

import com.jinteractive.gui.borders.WindowBorder;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class YesNoPrompt extends WindowDisplay {

	public LabelDisplay input;
	ButtonDisplay yesButton, noButton;
	public Callback yesCallback, noCallback, cancelCallback, defaultCallback = new Callback() {

		@Override
		public void action() {
			destroy();
		}

	};

	public YesNoPrompt(GraphicsPanel panel, Camera camera, String title, String question) {
		super(panel, camera, new Vector2D(), title);

		YesNoPrompt me = this;
		input = new LabelDisplay(panel, camera, question, new Vector2D());
		cancelCallback = yesCallback = noCallback = defaultCallback;
		yesButton = new ButtonDisplay(panel, camera, "Yes", new Color(75, 75, 75), camera) {
			public void action() {
				if (yesCallback != null) {
					yesCallback.action();
				}

			}

		};

		noButton = new ButtonDisplay(panel, camera, "No", new Color(75, 75, 75), camera) {
			public void action() {
				if (noCallback != null) {
					noCallback.action();
				}

			}

		};
		add(new SpaceDisplay(panel, camera, new Box(0, 0, 50, 15)));
		noButton.keepOutline = yesButton.keepOutline = false;
		noButton.getBorder().set(noButton.getBorder().bot, 30);
		yesButton.getBorder().set(yesButton.getBorder().bot, 30);
		((WindowBorder) getBorder()).closeCallback = cancelCallback;
		Row row = new Row(panel, camera);
		row.add(input);
		add(row);

		add((Display) Row.wrap(yesButton).add(noButton));
		add(new SpaceDisplay(panel, camera, new Box(0, 0, 50, 15)));

		input.takeFocus();
		getBorder().color = new Color(40, 40, 40);
		getBorder().backgroundColor = Color.BLACK;
	}

	@Override
	public void tick(float delta) {
		super.tick(delta);
		bounds.position.x = -bounds.size.x / 2;
		bounds.position.y = -bounds.size.y / 2;

	}

	public void action(String response) {

	}

}
