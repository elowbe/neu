package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class MenubarDisplay extends Row {

	public void addMenu(String menuTitle, Color menuColor, OptionCallback callback, String... options) {

		OptionsDisplay menuOptions = new OptionsDisplay(graphicsPanel, getCamera(), new Vector2D(), "", options);
		MenuButtonDisplay menuButton = new MenuButtonDisplay(graphicsPanel, getCamera(), menuTitle, menuColor,
				new Vector2D(graphicsPanel.getWidth() / 2, graphicsPanel.getHeight() / 2).sub(new Vector2D(25, 100)),
				menuOptions) {
			
			public void destroy() {
				super.destroy();
				menuOptions.destroy();
			}
		};
		menuButton.getBorder("outline").set(5, 25);
		menuOptions.getBorder("outline").color = Color.black;
		menuOptions.visible = false;
		graphicsPanel.addDisplay(menuOptions);
		graphicsPanel.addDisplay(menuButton);
		add(menuButton);
	}

	public MenubarDisplay(GraphicsPanel panel, Camera camera) {
		super(panel, camera);

	}

	ButtonDisplay runButton, stopButton, buildButton;
	LabelDisplay projectLabel;

	public void draw(Graphics2D g2d) {
		g2d.setColor(Color.black);
		g2d.fillRect(0, -5, bounds.getWidth() + 1, (int) bounds.size.y + 10);
		if (getTether() != null) {
			minimumWidth = getTether().bounds.size.x - 1;
		}
		super.draw(g2d);

	}

	public ContainerDisplay add(Display newChild) {
		if (newChild instanceof MenuButtonDisplay) {
			((MenuButtonDisplay) newChild).keepOutline = false;
		}
		return super.add(newChild);
	}
}
