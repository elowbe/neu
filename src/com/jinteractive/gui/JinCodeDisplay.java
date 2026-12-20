package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.io.File;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.MathEngine;
import com.jinteractive.math.Vector2D;

public class JinCodeDisplay extends TextDisplay {
	int borderGap = MonoDisplay.getFullCellWidth() * 2;
	boolean displayLineNumbers = true;
	public MathEngine mathEngine = new MathEngine();

	public JinCodeDisplay(GraphicsPanel graphicsPanel, Camera camera, Vector2D position, int columns,
			int minimumLines) {
		super(graphicsPanel, camera, position, columns, minimumLines);
		clipBounds = false;
	}

	public JinCodeDisplay(GraphicsPanel graphicsPanel, Camera camera, String title, Vector2D position, int columns,
			int minimumLines) {
		super(graphicsPanel, camera, title, position, columns, minimumLines);
		clipBounds = false;
	}

	public JinCodeDisplay(GraphicsPanel graphicsPanel, Camera camera, File file, String title, Vector2D position,
			int columns, int minimumLines) { 
		super(graphicsPanel, camera, file, title, position, columns, minimumLines);
		clipBounds = false;
	}

	public Box colorBounds = new Box(0, 0, 0, 0);

	@Override
	public void draw(Graphics2D g2d) {

		int c = 200;
		colorBounds = new Box(bounds.position.sub(new Vector2D(c, c)), bounds.size.add(new Vector2D(c * 2, c * 2)));
		// contagious border color
		float minDistance = Float.MAX_VALUE;
		// get closest waypoint

		minDistance = Float.MAX_VALUE;
		snap = true;
		
		if (displayLineNumbers) {

			for (int i = 0; i < lines(); i++) {
				String lineNumber = (i + 1) + " ";
				String line = getLine(i);
				int diff = line.length() - line.replaceAll("^\\s+", "").length();

				int linex = -g2d.getFontMetrics().stringWidth(lineNumber);

				int liney = (int) ((int) ((i) * MonoDisplay.getFullCellHeight()) + getBorder().top * 2.5f + 12);
				// g2d.fillRect(linex, liney, 100, 10);
				g2d.setColor(Color.gray);
				g2d.drawString(lineNumber, linex, liney);

				// draw indent indicators
				g2d.setColor(Color.darkGray);

				if (diff > 4 && line.trim().length() > 0) {
					for (int r = 4; r < diff - 1; r += 4) {
						g2d.fillRect(MonoDisplay.getFullCellWidth() * (r), liney - MonoDisplay.getFullCellHeight() / 2-4,
								6, MonoDisplay.getFullCellHeight());
					}
				}

			}
		}
		if (displayLineNumbers) {
			borderGap = MonoDisplay.getFullCellWidth() * (Math.max((lines() + "").length(),1) + 2);
		} else {
			borderGap = MonoDisplay.getFullCellWidth();
		}
		//borderGap = 50;
		
		if (getBorder("outline").isEnabled()) {

			getBorder("outline").left = borderGap;
			getBorder("outline").right = 0;
		}

		Vector2D mouse = graphicsPanel.cameras.get(0).getWorldMouse();
		if (getFocused() == this && bounds.contains(mouse)) {
			// panel.camera.canZoom = !(focused == this);
		}
			

		super.draw(g2d);

	}

	@Override
	public void think(Float delta) {
		super.think(delta);

	}

}
