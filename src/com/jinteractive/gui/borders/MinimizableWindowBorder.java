package com.jinteractive.gui.borders;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.util.function.Consumer;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.MonoDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

/**
 * WindowBorder with a minimize button
 * Uses a static callback pattern similar to AlertNode to allow customization
 */
public class MinimizableWindowBorder extends WindowBorder {
	private static Consumer<Column> minimizeCallback = null;
	
	protected Box minimizeButton;
	public boolean minimizeHover = false;
	public boolean canMinimize = true;

	public MinimizableWindowBorder(String label, String title, Display display, Color color, boolean enabled, float thickness,
			float top, float bot, float right, float left) {
		super(label, title, display, color, enabled, thickness, top, bot, right, left);
	}

	public MinimizableWindowBorder(String label, String title, Display display, Color color, boolean enabled, float thickness,
			float vertical, float horizontal) {
		super(label, title, display, color, enabled, thickness, vertical, horizontal);
	}
	
	/**
	 * Set the callback for minimize button clicks
	 * Similar to AlertNode.setAlertCallback pattern
	 */
	public static void setMinimizeCallback(Consumer<Column> callback) {
		minimizeCallback = callback;
	}

	public Box getMinimizeButton(int padding) {
		// Position minimize button to the left of close button
		return new Box(
				(int) (getBounds().size.x - MonoDisplay.getFullCellWidth() * 3.75 + padding / 2
						+ display.bounds.position.x - left + thickness),
				(int) (display.bounds.position.y - top + 4), 18, 18);
	}
	
	@Override
	public void draw(Graphics2D g2d) {
		if(isEnabled() == false) return;
		Shape save = g2d.getClip();
		try {
			g2d.setClip(null);
			super.draw(g2d);
			Vector2D mouse = display.getCamera().getWorldMouse();
			int padding = 10;

			// Update close button hover state
			closeButton = getCloseButton(padding);
			closeHover = isClosable && closeButton.contains(mouse);
			
			// Update minimize button hover state
			minimizeButton = getMinimizeButton(padding);
			minimizeHover = canMinimize && minimizeButton.contains(mouse);
			
			hoverBar = !closeHover && !minimizeHover && ((Display.getHovered() == null || Display.getHovered() == display) && getBounds().contains(mouse)
					&& (mouse.y - getBounds().position.y) > 0
					&& (mouse.y - getBounds().position.y) < MonoDisplay.getFullCellHeight() * 1.3f);
			
			if (closeHover || minimizeHover) {
				display.canMove = false;
			} else {
				display.canMove = true;
			}
			
			// Draw minimize button (yellow/orange like Windows)
			if (canMinimize) {
				if (minimizeHover) {
					g2d.setColor(new Color(255, 200, 0)); // Darker yellow on hover
				} else {
					g2d.setColor(new Color(255, 220, 50)); // Yellow
				}
				g2d.fillOval(minimizeButton.getX(), minimizeButton.getY(), minimizeButton.getWidth(), minimizeButton.getHeight());
			}
			
			// Draw close button (existing code)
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
		
		// Update hover states
		if (minimizeButton != null && canMinimize) {
			minimizeHover = minimizeButton.contains(mouse);
		} else {
			minimizeHover = false;
		}
		
		if (closeButton != null && isClosable) {
			closeHover = closeButton.contains(mouse);
		} else {
			closeHover = false;
		}
		
		// Check if minimize button was clicked
		if (canMinimize && button == ButtonType.LEFT && minimizeHover
				&& (Display.getHovered() == null || Display.getHovered() == display
						|| Display.getHovered().getCameraIndex() < display.getCameraIndex()
						|| (Display.getHovered().getCameraIndex() == display.getCameraIndex()
								&& (Display.getHovered().elevation < display.elevation)))) {
			
			display.graphicsPanel.setCustomCursor(display.graphicsPanel.getHand());
			if (display instanceof Column && minimizeCallback != null) {
				minimizeCallback.accept((Column) display);
			}
		}
		
		// Check if close button was clicked (existing code)
		if (isClosable && button == ButtonType.LEFT && closeHover
				&& (Display.getHovered() == null || Display.getHovered() == display
						|| Display.getHovered().getCameraIndex() < display.getCameraIndex()
						|| (Display.getHovered().getCameraIndex() == display.getCameraIndex()
								&& (Display.getHovered().elevation < display.elevation)))) {
			
			display.graphicsPanel.setCustomCursor(display.graphicsPanel.getHand());
			if (canClose) {
				closeCallback.action();
			}
		}
	}
}
