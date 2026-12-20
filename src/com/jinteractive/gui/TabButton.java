package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class TabButton extends ButtonDisplay {
	// public ButtonDisplay closeButton;

	public boolean canClose = true;
	private Callback closeCallback = null;

	public TabButton(GraphicsPanel panel, Camera camera, Vector2D position, String title) {
		super(panel, camera, title, Color.black, position);
		getBorder().backgroundColor = new Color(0, 0, 0, 255);
		getBorder().color = new Color(50, 50, 50, 255);
		getBorder().thickness = 2;
		borderColor = new Color(50, 50, 50, 255);
		movable = false;
		TabButton self = this;

	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		super.onMouseDown(mouse, button);

		Vector2D m = getCamera().getWorldMouse();
		if (button == ButtonType.LEFT) {

			if (hoverClose()) {
				closeCallback.action();
			} else if (isEnabled() && isHovered()) {
				action();
			}

		}
	}

	private boolean hoverClose() {
		if (!canClose) {
			return false;
		}
		Vector2D mouse = getCamera().getWorldMouse();
		return getHovered() == this && mouse.x - getBorder().getBounds().position.x > 0
				&& mouse.x - getBorder().getBounds().position.x < 30;
	}

	@Override
	public boolean isHovered() {
		// TODO Auto-generated method stub
		return super.isHovered() && !hoverClose();
	}

	public void draw(Graphics2D g2d) {
		getBorder().backgroundColor = new Color(15, 15, 15);
		
		getBorder().backgroundColor = getBorder().backgroundColor;
		getBorder().left = 35;
		getBorder().top = 3;

		getBorder().bot = -1;
		super.draw(g2d);

		
		if (hoverClose() && isEnabled()) {
			
			disabledCursor = graphicsPanel.getHand();
			getBorder().color=Colors.red;
			g2d.setColor(Colors.red);
			g2d.fillRect((int) (-getBorder().left+2), -1, 28, (int) bounds.size.y - 2);
			g2d.setColor(Color.black);
		} else {
			g2d.setColor(borderColor);
			g2d.fillRect((int) (-getBorder().left+2), -1, 28, (int) bounds.size.y - 2);
			if (isHovered()) {
				g2d.setColor(Colors.red);
			} else {
				g2d.setColor(Colors.red);
			}
			disabledCursor = graphicsPanel.getDef();
			
		}
		if (isEnabled() && canClose) {

		} else {
			g2d.setColor(Colors.gray);
		}
		g2d.fillOval(-25, (int) (bounds.size.y / 2 - 12 / 2-2), 12, 12);

	}

	public void setCloseCallback(Callback callback) {
		closeCallback = callback;
	}

	public void close() {
		closeCallback.action();
	}

	public void destroy() {

		super.destroy();

	}
}
