package com.jinteractive.gui.borders;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;
import java.io.Serializable;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.InputModule;
import com.jinteractive.math.Vector2D;

public class Border implements Serializable, InputModule {
	protected Display display;

	public float top, right, bot, left;
	public Color color, backgroundColor = Color.black, accentColor = new Color(0, 0, 0, 0);
	public String label;
	private boolean enabled = true;
	public float thickness;
	public Cursor hoverCursor;
	public boolean drawBackgroundBorder;
	public boolean drawBackground = true;
	public boolean isClosable = true;

	public Border(String label, Display display, Color color, boolean enabled, float thickness, float top, float bot,
			float right, float left) {
		this.display = display;
		this.top = top;
		this.right = right;
		this.bot = bot;
		this.left = left;

		this.color = color;
		this.label = label;
		this.setEnabled(enabled);
		this.thickness = thickness;
		setStroke(new BasicStroke(thickness));
	}

	public Border(String label, Display display, Color color, boolean enabled, float thickness, float vertical,
			float horizontal) {
		this(label, display, color, enabled, thickness, vertical, vertical, horizontal, horizontal);
	}

	public Border(Display display) {
		this("outline", display, Color.white, false, 1, 10, 15);
	}

	public static int CORNER_RADIUS = 16;
	public boolean ignoreCornerRadius;
	public boolean drawShadow;
	private BasicStroke stroke = new BasicStroke(1);

	public void tick(float delta) {
	}

	public void draw(Graphics2D g2d) {

		if (isEnabled()) {
			Box scaled = getRect();
			// Vector sizeDiff = scaled.size.sub(display.bounds.size);
			if (thickness != getStroke().getLineWidth()) {
				setStroke(new BasicStroke(thickness));
			}
			g2d.setStroke(getStroke());
			int corderRadius = ignoreCornerRadius ? 0 : CORNER_RADIUS;
//			if (drawShadow && (display.graphicsPanel.performanceMode == PerformanceMode.HIGH
//					|| display.graphicsPanel.performanceMode == PerformanceMode.PERFECT)) {
//				g2d.setColor(new Color(0, 0, 0));
//				if (ignoreCornerRadius) {
//					g2d.fillRect((int) (display.bounds.position.x - left), (int) (display.bounds.position.y - top),
//							(int) (scaled.size.x), (int) (scaled.size.y));
//				} else {
//					g2d.fillRoundRect((int) (display.bounds.position.x - left), (int) (display.bounds.position.y - top),
//							(int) (scaled.size.x), (int) (scaled.size.y), corderRadius, corderRadius);
//				}
//			}
			if (backgroundColor != null) {
				g2d.setColor(backgroundColor);
				g2d.fillRoundRect((int) (display.bounds.position.x - left + thickness),
						(int) (display.bounds.position.y - top + thickness), (int) (scaled.size.x - thickness * 2),
						(int) (scaled.size.y - thickness * 2), corderRadius, corderRadius);
			}
			if (this instanceof WindowBorder && display instanceof Node) {
				g2d.setColor(accentColor);
			} else {
				g2d.setColor(color);
			}

			if (ignoreCornerRadius) {
				g2d.drawRect((int) (display.bounds.position.x - left + thickness),
						(int) (display.bounds.position.y - top + thickness), (int) (scaled.size.x - thickness * 2),
						(int) (scaled.size.y - thickness * 2));
			} else {
				g2d.drawRoundRect((int) (display.bounds.position.x - left + thickness),
						(int) (display.bounds.position.y - top + thickness), (int) (scaled.size.x - thickness * 2),
						(int) (scaled.size.y - thickness * 2), corderRadius, corderRadius);
			}
		}

	}

	public void set(float top, float bot, float right, float left) {
		this.top = top;
		this.right = right;
		this.bot = bot;
		this.left = left;
	}

	public void set(float vertical, float horizontal) {
		set(vertical, vertical, horizontal, horizontal);
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public void destroy() {
	}

	protected Box getRect() {
		Box scaled = new Box(display.bounds.position, display.bounds.size.add(new Vector2D(left + right, top + bot)));
		return new Box(display.bounds.position.x - left, display.bounds.position.y - top,
				display.bounds.size.x + left + right, display.bounds.size.y + top + bot);
	}

	public Box getBounds() {
		return getRect();
	}

	public void setVertical(Border border) {
		set(border.top, border.bot, right, left);
	}

	public void setHorizontal(Border border) {
		set(top, bot, border.right, border.left);
	}

	public BasicStroke getStroke() {
		return stroke;
	}

	public void setStroke(BasicStroke stroke) {
		this.stroke = stroke;
	}

	@Override
	public void onMouseDown(ButtonType button) {
	}

	@Override
	public void onMouseUp(ButtonType button) {
	}

	@Override
	public void onMouseDrag(ButtonType button) {
	}

	@Override
	public void onScroll(int amount, boolean hor, boolean ctrl) {
	}
}
