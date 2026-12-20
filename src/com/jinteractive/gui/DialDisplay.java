package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class DialDisplay extends Display {
	static final BasicStroke stroke = new BasicStroke(4);
	public float value = 0;// 0-1
	boolean findAngle;

	public DialDisplay(GraphicsPanel panel, Camera camera) {
		super(panel, camera, new Box(0, 0, 140, 140));

		movable = false;
		hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		hoverable = true;
	}

	public Object getValue() {
		return value;
	}

	public boolean drawTicks = true;
	public boolean drawZero = true;
	public Color outlineColor = Colors.white;

	public void draw(Graphics2D g2d) {
		g2d.setStroke(stroke);
		
		float ticks = 16;
		
		for (int i = 0; i < ticks; i++) {
			g2d.setColor(Color.gray);
			float lon = .75f;
			g2d.setStroke(new BasicStroke(2));
			if (i == 0) {
				lon = 2;
				g2d.setColor(Colors.red);
				g2d.setStroke(new BasicStroke(4));
				lon = 1.6f;
			}

			g2d.drawLine(
					(int) (Math.cos((value + (float) i / ticks) * 2f * Math.PI) * (bounds.size.x / 2 - 3)
							+ bounds.size.x / 2),
					(int) (Math.sin((value + (float) i / ticks) * 2f * Math.PI) * (bounds.size.y / 2 - 3)
							+ bounds.size.y / 2),
					(int) (Math.cos((value + (float) i / ticks) * 2f * Math.PI) * (bounds.size.x / 2 - 15 * lon)
							+ bounds.size.x / 2),
					(int) (Math.sin((value + (float) i / ticks) * 2f * Math.PI) * (bounds.size.y / 2 - 15 * lon)
							+ bounds.size.y / 2));
			if (!drawTicks) {
				break;
			}
		}

		g2d.setStroke(stroke);
		g2d.setColor(outlineColor);
		/// g2d.drawRect(0, 0, (int) bounds.size.x, (int) bounds.size.y);
		g2d.setStroke(new BasicStroke(4));
		if (drawZero) {
			g2d.drawLine((int) (bounds.size.x) + 2, (int) (bounds.size.y / 2), (int) (bounds.size.x) + 10,
					(int) (bounds.size.y / 2));
		}
		g2d.setColor(outlineColor);
		g2d.setStroke(stroke);
		int topSize = 100;
//		g2d.fillOval((int) (bounds.size.x / 2 - topSize / 2f / 200f * bounds.size.y),
//				(int) (bounds.size.y / 2 - topSize / 2f / 200f * bounds.size.y), (int) (topSize / 200f * bounds.size.y),
//				(int) (topSize / 200f * bounds.size.y));
		g2d.drawOval(0, 0, (int) bounds.size.x, (int) bounds.size.y);
		g2d.setStroke(Settings.resetStroke);
	}

	public void think(Float delta) {
		if (findAngle && isEnabled()) {
			Vector2D mouseDiff = getCamera().getWorldMouse().sub(bounds.getCenter());
			float angle = (float) (mouseDiff.direction());
			if (angle < 0) {
				angle += 2f * Math.PI;
			}
			float newValue = (float) ((angle) / (2f * Math.PI));
			if (Math.abs(value - newValue) < .5) {
				value = (float) ((angle) / (2f * Math.PI));
			}
			value = clamp(-1f, value, 1f);
		}
		
	}

	public static float clamp(float min, float x, float max) {
		return (float) Math.max(min, Math.min(max, x));
	}

	public void onFocus() {
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT) {
			findAngle = true;
		}
	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
		findAngle = false;
	}

	public void onScroll(Vector2D mouse, int amount) {
	}
}