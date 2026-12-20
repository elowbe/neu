package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class TrackpadDisplay extends SliderDisplay {
	public Vector2D value2D = new Vector2D();
	public SliderDisplay sliderY;

	public TrackpadDisplay(GraphicsPanel panel, Camera camera, Box bounds, float valueX, float valueY) {
		super(panel, camera, bounds, valueX);
		SliderDisplay self = this;
		sliderY = new SliderDisplay(panel, camera, bounds, valueY) {
			public void onMouseDown(Vector2D mouse, ButtonType button) {
				if (button.equals(ButtonType.LEFT)) {
					if (isHovered() || self.isHovered()) {
						seek = true;
					}
				}
			}
		};
		sliderY.background = new Color(0, 0, 0, 0);
		sliderY.orientation = SliderDisplay.VERTICAL;
		sliderY.tether(this);

		movable = false;
		hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		hoverable = true;
		isBar = false;
		sliderY.isBar = false;
		drawLabel = false;
		sliderY.drawLabel = false;
		sliderY.getBorder().setEnabled(false);
		sliderY.drawBox = false;
	}

	public TrackpadDisplay(GraphicsPanel panel, Camera camera, Box bounds, float value) {
		this(panel, camera, bounds, value, value);
		hoverCursor = new Cursor(Cursor.HAND_CURSOR);
		hoverable = true;
		movable = false;
	}

	@Override
	public void draw(Graphics2D g2d) {
		super.draw(g2d);
		sliderY.selectable = selectable;
		graphicsPanel.addDisplay(sliderY);

		sliderY.setCamera(getCamera());
		value2D.x = (float) super.value;
		value2D.y = (float) sliderY.value;
		if (!isBar) {
			getBorder().ignoreCornerRadius = true;
		} else {
			getBorder().ignoreCornerRadius = false;
		}
	}

	public void setValue(Vector2D newValue) {
		value2D.set(newValue);
		super.value = newValue.x;
		sliderY.value = newValue.y;

	}

	public Vector2D get2DValue() {
		return this.value2D;
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button.equals(ButtonType.LEFT)) {
			if (isHovered() || sliderY.isHovered()) {
				seek = true;
			}
		}
	}
}
