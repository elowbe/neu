package com.neoloom.gui;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.Row;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;

public class MenuBarDisplay extends Row {
	public int height = 12;
	float y;
	public Color color = Colors.black;

	public MenuBarDisplay(GraphicsPanel panel, Camera camera, float y) {
		super(panel, camera);
		this.y = y;
	}

	private boolean nativeMenu;

	public void setNativeMenu(boolean nativeMenu) {
		this.nativeMenu = nativeMenu;
		setVisible(!nativeMenu);
		resize();
	}

	@Override
	public void resize() {
		super.resize();
		if (nativeMenu) {
			bounds.size.y = 0;
		}
	}

	/** Uses the same option callbacks as the canvas menu. Call on the Swing EDT. */
	public javax.swing.JMenuBar createNativeMenuBar() {
		javax.swing.JMenuBar bar = new javax.swing.JMenuBar();
		for (com.jinteractive.gui.Display child : children) {
			if (child instanceof MenuButtonDisplay button && button.menuOptions != null) {
				bar.add(button.createNativeMenu());
			}
		}
		return bar;
	}

	@Override
	public void draw(Graphics2D g2d) {
		height = 22;
		bounds.position.set(-graphicsPanel.getWidth() / 2, -graphicsPanel.getHeight() / 2 + y);
		// TODO Auto-generated method stub
		g2d.setColor(color);
		g2d.fillRect(0, 0, graphicsPanel.getWidth(), height + 1);
		g2d.drawRect(0, 0, graphicsPanel.getWidth(), height + 1);
		g2d.drawRect(-1, -1, graphicsPanel.getWidth() + 2, height + 2);
		super.draw(g2d);
	}

	@Override
	public boolean onScreen() {
		// TODO Auto-generated method stub
		return true;
	}

}
