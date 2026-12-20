package com.jinteractive.gui;

import java.awt.Color;
import java.awt.event.KeyEvent;
import java.util.Arrays;

import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;

public class AssistOptionsDisplay extends TextDisplay {
	int originalCursor = 0;
	InputDisplay targetDisplay;
	public String[] responses;

	public AssistOptionsDisplay(InputDisplay targetDisplay, String title) {
		super(targetDisplay.graphicsPanel, targetDisplay.getCamera(), title, new Vector2D(), 1, 1);
		this.targetDisplay = targetDisplay;
		getBorder("outline").color = Color.blue;
		focusable = true;
		originalCursor = targetDisplay.cursor;
		dynamic = true;
		setEnabled(false);
	}

	public AssistOptionsDisplay(InputDisplay targetDisplay) {
		this(targetDisplay, "");

	}

	public void think(Float delta) {
		super.think(delta);

		if (targetDisplay.cursor != originalCursor) {
			destroy();
		}
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		super.onMouseDown(mouse, button);
		if (!bounds.contains(getCamera().getWorldMouse())) {
			destroy();
		}
	}

	public void keyPressed(KeyEvent e) {
		int key = e.getKeyCode();

		if (key == KeyEvent.VK_ENTER) {
			if (newLineCallback != null)
				newLineCallback.action();
		} else {
			destroy();
		}
	}
}