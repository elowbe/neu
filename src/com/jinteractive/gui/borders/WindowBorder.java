package com.jinteractive.gui.borders;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Shape;

import javax.sound.sampled.Clip;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Callback;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.MonoDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class WindowBorder extends TitledBorder {
	public Callback closeCallback = new Callback() {
		@Override
		public void action() {
			if (!canClose)
				return;
			if (hide) {
				display.visible = false;
				// display.hidden = true;
			} else {
				display.destroy();
			}
		}

	};
	public boolean canClose = true;

	public WindowBorder(String label, String title, Display display, Color color, boolean enabled, float thickness,
			float top, float bot, float right, float left) {
		super(label, title, display, color, enabled, thickness, top, bot, right, left);

	}

	public WindowBorder(String label, String title, Display display, Color color, boolean enabled, float thickness,
			float vertical, float horizontal) {
		super(label, title, display, color, enabled, thickness, vertical, horizontal);

	}

	protected Box closeButton;
	public boolean closeHover = false, hoverBar;
	public boolean hide = false;

	@Override
	public void tick(float delta) {
		super.tick(delta);

	}

	public Box getCloseButton(int padding) {
		return new Box(
				(int) (getBounds().size.x - MonoDisplay.getFullCellWidth() * 2 + padding / 2
						+ display.bounds.position.x - left + thickness),
				(int) (display.bounds.position.y - top - 24), 18, 18);
	}
	
	public void draw(Graphics2D g2d) {
		
		if(isEnabled() == false) return;
		Shape save = g2d.getClip();
		try {
			g2d.setClip(null);
			super.draw(g2d);
			Vector2D mouse = display.getCamera().getWorldMouse();
			int padding = 10;

			closeButton = getCloseButton(padding);
			closeHover = isClosable && closeButton.contains(mouse);
			hoverBar = !closeHover && ((Display.getHovered() == null || Display.getHovered() == display) && getBounds().contains(mouse)
					&& (mouse.y - getBounds().position.y) > 0
					&& (mouse.y - getBounds().position.y) < MonoDisplay.getFullCellHeight() * 1.3f);
			if (closeHover) {
				display.canMove = false;
			} else {
				display.canMove = true;
			}
			if (canClose) {
				if (closeHover) {
					g2d.setColor(Colors.red.darker().darker());
				} else {
					g2d.setColor(Colors.red);
				}
			} else {
				g2d.setColor(Colors.gray);
			}
			drawBackground = false;
			drawBackgroundBorder = false;
//		drawLabel(g2d, "o", (int) (getBounds().size.x - MonoDisplay.getFullCellWidth() *2 + padding / 2 + display.bounds.position.x - left + thickness),
//				(int) (display.bounds.position.y - top - 4));
			if (isClosable) {
				g2d.fillOval(closeButton.getX(), closeButton.getY(), closeButton.getWidth(), closeButton.getHeight());
			}
		} finally {
			g2d.setClip(save);
		}
	}

	@Override
	public void onMouseUp(ButtonType button) {
		super.onMouseUp(button);
		Vector2D mouse = display.getCamera().getWorldMouse();
		if (closeButton != null && isClosable) {
			closeHover = closeButton.contains(mouse);
			
		} else {
			closeHover = false;
		}
		
		if (isClosable && button == ButtonType.LEFT && closeHover
				&& (Display.getHovered() == null || Display.getHovered() == display
						|| Display.getHovered().getCameraIndex() < display.getCameraIndex()
						|| (Display.getHovered().getCameraIndex() == display.getCameraIndex()
								&& (Display.getHovered().elevation < display.elevation )))) {
			
			display.graphicsPanel.setCustomCursor(display.graphicsPanel.getHand());
			if (canClose) {
				closeCallback.action();
			}
		}

	}

	public void onMouseDown(ButtonType button) {
		Vector2D mouse = display.getCamera().getWorldMouse();

		if (getBounds().contains(mouse) && (Display.getHovered() == null || Display.getHovered() == display
				|| Display.getHovered().getCameraIndex() < display.getCameraIndex())) {
			display.graphicsPanel.bringToFront(display);
		}
	}
}
