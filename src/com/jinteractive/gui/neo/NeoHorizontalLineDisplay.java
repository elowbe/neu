package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Stroke;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;

public class NeoHorizontalLineDisplay extends Display {
	private int length;
	private Color lineColor;
	private float thickness;

	public NeoHorizontalLineDisplay(Camera camera, int length, Color lineColor, float thickness) {
		super(camera.graphicsPanel, camera, new Box());
		this.length = length;
		this.lineColor = lineColor;
		this.thickness = thickness;
	}

	@Override
	public void draw(Graphics2D g2d) {
		// Set the line color
		g2d.setColor(lineColor);
		
		// Set the line thickness
		Stroke oldStroke = g2d.getStroke();
		g2d.setStroke(new BasicStroke(thickness, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		
		// Draw horizontal line
		int yPos = (int)(thickness / 2);
		g2d.drawLine(0, yPos, length, yPos);
		
		// Restore original stroke
		g2d.setStroke(oldStroke);
		
		// Update bounds
		bounds.size.x = length;
		bounds.size.y = (int)thickness;
	}

	@Override
	public void think(Float delta) {
		// No animation logic needed
	}

	@Override
	public void onFocus() {
		// Handle focus if needed
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// Handle mouse down if needed
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// Handle mouse up if needed
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// Handle scrolling if needed
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	// Getters and setters
	public int getLength() {
		return length;
	}

	public void setLength(int length) {
		this.length = length;
	}

	public Color getLineColor() {
		return lineColor;
	}

	public void setLineColor(Color lineColor) {
		this.lineColor = lineColor;
	}

	public float getThickness() {
		return thickness;
	}

	public void setThickness(float thickness) {
		this.thickness = thickness;
	}
}



















