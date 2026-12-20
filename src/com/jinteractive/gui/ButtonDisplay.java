package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class ButtonDisplay extends InputDisplay {
	public Callback callback;
	final static Color disabledColor = new Color(40, 40, 40);
	public boolean hovered;
	public boolean keepOutline = true;

	public ButtonDisplay(GraphicsPanel panel, Camera camera, String text, Color borderColor, Vector2D position) {
		super(panel, camera, "", position, text.length(), 1);
		setBorder(new Border("outline", this, defaultColor, true, 2.5f,
				5, 15));
		setText(text);
		editable = false;
		selectable = false;
		movable = false;
		focusable = false;
		this.borderColor = borderColor;
		getBorder().setEnabled(true);
		getBorder().color = borderColor;
		getBorder().backgroundColor = Colors.black;
		getBorder().thickness = 3;
		showCursor = false;
		hoverCursor = graphicsPanel.getHand();
		shortcuts = null;
	}

	@Override
	public void rightClickMenuRequest() {
		// super.rightClickMenuRequest();
	}

	public void think(Float delta) {
		super.think(delta);
		// clearInvertTable();
		Vector2D mouse = getCamera().getWorldMouse();
		if (isEnabled()) {

		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		selectable = false;
		showMouseCursor = false;

		if (isEnabled() && visible) {

			Vector2D mouse = getCamera().getWorldMouse();

			if (isHovered()) {
				tempColorRow(0, 0xff000000);
				getBorder().color = Color.white;
				getBorder().backgroundColor = Color.WHITE;

				hovered = true;
			} else {
				if (keepOutline) {
					getBorder().color = Color.white;
				} else {
					getBorder().color = borderColor;
				}
				getBorder().backgroundColor = Colors.black;
				hovered = false;
			}
		} else {
			getBorder().color = disabledColor;
			getBorder().backgroundColor = disabledColor;
			hovered = false;
		}
		super.draw(g2d);
	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
		super.onMouseUp(mouse, button);

		Vector2D m = getCamera().getWorldMouse();
		if (button == ButtonType.LEFT && isEnabled()) {
			if (isHovered()) {
				action();
			}
		}
	}

	public void action() {
		if (callback != null) {
			callback.action();
		}
	}

}
