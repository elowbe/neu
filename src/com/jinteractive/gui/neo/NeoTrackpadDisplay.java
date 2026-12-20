package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.Collection;

import org.json.JSONArray;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class NeoTrackpadDisplay extends Display implements ValuableDisplay {
	private static final long serialVersionUID = 1L;
	String label;
	public double cursorX, cursorY;
	private double targetX, targetY;
	public Color color = NeoTheme.ACCENT;

	public NeoTrackpadDisplay(Camera camera, Font font, String label, Number width, Number height) {
		super(camera.graphicsPanel, camera, new Box(0, 0, 1, 1));
		this.font = font;
		this.label = label;
		bounds.size.x = width.floatValue();
		bounds.size.y = height.floatValue();
		hoverCursor = graphicsPanel.getHand();

	}

	@Override
	public void draw(Graphics2D g2d) {
		if (selecting) {
			if (isHovered() && isEnabled()) {
				Vector2D diff = getCamera().getWorldMouse().sub(bounds.getCenter());
				targetX = cursorX = 2 * diff.getX() / (double) bounds.getWidth();
				targetY = cursorY = 2 * diff.getY() / (double) bounds.getHeight();
			}
		} else {

		}

		cursorX += (targetX - cursorX) * .1f;
		cursorY += (targetY - cursorY) * .1f;
		cursorX = Math.min(1, Math.max(-1, cursorX));
		cursorY = Math.min(1, Math.max(-1, cursorY));
		double width = bounds.getWidth();
		double height = bounds.getHeight();

		g2d.setColor(NeoTheme.BACKGROUND);
		g2d.fillRoundRect(0, 0, (int) width, (int) height, 12, 12);
		g2d.setColor(NeoTheme.BORDER);
		g2d.drawRoundRect(0, 0, (int) width, (int) height, 12, 12);

		g2d.setColor(color.darker());

		// draw x
		g2d.fillRect((int) (width / 2 + (cursorX * width / 2)), 0, 3, (int) height);

		// draw y
		g2d.fillRect(0, (int) (height / 2 + (cursorY * height / 2)), (int) width, 3);

		g2d.setColor(color);

		// draw border
		g2d.drawRoundRect(0, 0, (int) width, (int) height, 16, 16);
	}

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		if (isHovered() && isEnabled()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub

	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			Vector2D diff = getCamera().getWorldMouse().sub(bounds.getCenter());
			selecting = true;

			targetX = cursorX = Math.min(1, Math.max(-1, 2 * diff.getX() / (double) bounds.getWidth()));
			targetX = cursorY = Math.min(1, Math.max(-1, 2 * diff.getY() / (double) bounds.getHeight()));
		}
	}

	boolean selecting;

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		selecting = false;
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub

	}

	@Override
	public Object getValue() {
		Number[] output = new Number[] { cursorX, cursorY };
		return output;
	}

	@Override
	public void setValue(Object value) {
		if (selecting)
			return;
		// TODO Auto-generated method stub
		if (value instanceof Number[]) {
			Number[] arr = (Number[]) value;
			if (arr.length >= 2) {
				targetX = arr[0].doubleValue();
				targetY = arr[1].doubleValue();

			}
		} else if (value instanceof JSONArray) {
			JSONArray arr = (JSONArray) value;
			if (arr.length() >= 2) {
				targetX = arr.getDouble(0);
				targetY = arr.getDouble(1);
			}
		}
	}

}
