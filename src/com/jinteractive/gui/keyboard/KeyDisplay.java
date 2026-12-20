package com.jinteractive.gui.keyboard;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.ButtonDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class KeyDisplay extends ButtonDisplay {
	public static Box keyBounds = new Box(0, 0, 64, 64);
	String key;
	KeyboardDisplay keyboard;

	public KeyDisplay(KeyboardDisplay keyboard, String key) {
		super(keyboard.graphicsPanel, keyboard.getCamera(), " ", Color.black, new Vector2D());
		this.key = key;
		this.keyboard = keyboard;
		focusable = false;
		getBorder().set(5, 15);
		setState();

	}

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		keepOutline = false;

		super.think(delta);
		borderColor = new Color(75,75,75);

	}

	@Override
	public void draw(Graphics2D g2d) {
		setState();

		super.draw(g2d);
	}

	public void setState() {
		if (key.toLowerCase().contains("del") || key.toLowerCase().contains("shift")
				|| key.toLowerCase().contains("tab") || key.toLowerCase().contains("enter")
				|| key.toLowerCase().contains("undo") || key.toLowerCase().contains("redo")) {
			minimumColumns = key.length();
			setText(key);
			dynamic = true;
		} else {
			minimumColumns = 1;
			if (key.length() > keyboard.state) {
				setText(key.charAt(keyboard.state) + "");
			}

		}

	}

	@Override
	public void mouseDown(Vector2D mouse, ButtonType button) {
		super.mouseDown(mouse, button);
		if (isHovered() && button == ButtonType.LEFT) {

			if (key.toLowerCase().contains("del")) {
				if (Display.getFocused() != null && Display.getFocused() instanceof InputDisplay) {
					InputDisplay input = (InputDisplay) Display.getFocused();
					input.backspace();
				}
			} else if (key.toLowerCase().contains("shift")) {
				keyboard.state = (keyboard.state + 1) % 2;
			} else if (key.toLowerCase().contains("tab")) {
				if (Display.getFocused() != null && Display.getFocused() instanceof InputDisplay) {
					InputDisplay input = (InputDisplay) Display.getFocused();
					for (int i = 0; i < 4; i++) {
						input.type(' ');
					}
				}
			} else if (key.toLowerCase().contains("undo")) {
				if (Display.getFocused() != null && Display.getFocused() instanceof InputDisplay) {
					InputDisplay input = (InputDisplay) Display.getFocused();
					input.undo();
				}
			} else if (key.toLowerCase().contains("redo")) {
				if (Display.getFocused() != null && Display.getFocused() instanceof InputDisplay) {
					InputDisplay input = (InputDisplay) Display.getFocused();
					input.redo();
				}
			} else if (key.toLowerCase().contains("enter")) {
				if (Display.getFocused() != null && Display.getFocused() instanceof InputDisplay) {
					InputDisplay input = (InputDisplay) Display.getFocused();
					input.type('\n');
					input.newLine();
				}
			} else {
				if (Display.getFocused() != null && Display.getFocused() instanceof InputDisplay) {
					InputDisplay input = (InputDisplay) Display.getFocused();
					input.type(key.charAt(keyboard.state));
					keyboard.state = 0;
				}
			}
		}
	}
}
