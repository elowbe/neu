package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.gui.borders.WindowBorder;
import com.jinteractive.main.Camera;
import com.jinteractive.gui.neo.NeoWindowChrome;
import java.awt.RenderingHints;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class WindowDisplay extends Column {
	TitledBorder titleBorder;

	public WindowDisplay(GraphicsPanel panel, Camera camera, Vector2D position, String title) {
		super(panel, camera, position);
		titleBorder = new FloatingBorder(this, title);
		setBorder(titleBorder);
		movable = true;
	}

	/** Keep window chrome separate from the titled borders used on canvas nodes. */
	private static final class FloatingBorder extends WindowBorder {
		FloatingBorder(WindowDisplay window, String title) {
			super("outline", title, window, NeoWindowChrome.HAIRLINE, true, 1,
					NeoWindowChrome.HEADER, 16, 14, 14);
			backgroundColor = Color.BLACK;
		}

		@Override
		public Box getBounds() {
			return getRect();
		}

		@Override
		public Box getCloseButton(int padding) {
			Box box = getBounds();
			int size = NeoWindowChrome.BUTTON;
			return new Box(box.getX() + box.getWidth() - size - padding,
					box.getY() + (NeoWindowChrome.HEADER - size) / 2, size, size);
		}

		@Override
		public void draw(Graphics2D target) {
			if (!isEnabled())
				return;
			Box box = getBounds();
			Vector2D mouse = display.getCamera().getWorldMouse();
			closeButton = getCloseButton(18);
			closeHover = isClosable && closeButton.contains(mouse);
			hoverBar = !closeHover && box.contains(mouse) && mouse.y < box.getY() + NeoWindowChrome.HEADER;
			display.canMove = !closeHover;
			Graphics2D g = (Graphics2D) target.create();
			try {
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g.translate(box.getX(), box.getY());
				int w = box.getWidth(), h = box.getHeight(), arc = NeoWindowChrome.ARC;
				g.setColor(backgroundColor);
				g.fillRoundRect(0, 0, w, h, arc, arc);
				g.setColor(color);
				g.setStroke(getStroke());
				g.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);
				NeoWindowChrome.header(g, w, NeoWindowChrome.HEADER, isClosable ? 58 : 18,
						getTitle(), null, null, null, font);
				if (isClosable) {
					g.translate(-box.getX(), -box.getY());
					NeoWindowChrome.control(g, closeButton.getRectangle(), closeHover && canClose ? 1f : 0f, true);
				}
			} finally {
				g.dispose();
			}
		}
	}

	public void draw(Graphics2D g2d) {

		if (bounds.contains(getCamera().getWorldMouse()) && visible && !hidden ) {
			graphicsPanel.cameras.get(0).canPan = false;
		}
		super.draw(g2d);
	}

	public void setTitle(String title) {
		titleBorder.setTitle(title);
	}

}
