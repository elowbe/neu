package com.neoloom.gui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * A small tab hanging off the agent panel's left border, level with its header,
 * that shows and hides the panel. While the panel is hidden the tab stays at the
 * window's right edge, so the panel can always be brought back.
 */
public class AgentToggleDisplay extends Display {
	private static final long serialVersionUID = 1L;

	/** As tall as the panel's header row, with room for the arrow and the brain. */
	private static final int H = TabBarDisplay.HEIGHT;
	private static final int W = 46;
	/** Gap from the panel's top to the tab. */
	private static final float TOP = 0;
	/** Same gray as the panel borders. */
	private static final Color EDGE = new Color(0x1C1C20);

	private static final int ARROW_SIZE = 22;
	private static final Icon HIDE = IconFontSwing.buildIcon(FontAwesome.ANGLE_RIGHT, ARROW_SIZE, NeuUI.DIM);
	private static final Icon HIDE_HOVER = IconFontSwing.buildIcon(FontAwesome.ANGLE_RIGHT, ARROW_SIZE, NeuUI.TEXT);
	private static final Icon SHOW = IconFontSwing.buildIcon(FontAwesome.ANGLE_LEFT, ARROW_SIZE, NeuUI.DIM);
	private static final Icon SHOW_HOVER = IconFontSwing.buildIcon(FontAwesome.ANGLE_LEFT, ARROW_SIZE, NeuUI.TEXT);
	private Icon brain;
	private Color brainColor;

	private final AIChatDisplay panel;
	private float hover, hoverTime;
	private boolean pressed;
	private long lastFrameNanos;

	public AgentToggleDisplay(Neu neu, AIChatDisplay panel) {
		super(neu, panel.getCamera(), new Box(0, 0, W, H));
		this.panel = panel;
		focusable = false;
		movable = false;
		elevation = 3;
	}

	/**
	 * Pins the tab just outside the panel's left edge, leaving the panel's own border
	 * (which glows while resizing) as the line between tab and header; while the
	 * panel is hidden the tab sits at {@code windowRight}.
	 */
	public void place(float windowRight) {
		float x = panel.visible ? panel.bounds.position.x - W : windowRight - W;
		bounds.position.set(x, panel.bounds.position.y + TOP);
		bounds.size.set(W, H);
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void draw(Graphics2D g2d) {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		boolean hot = isHovered();
		hover = NeuUI.damp(hover, hot ? 1f : 0f, 22f, dt);
		hoverTime = hot ? hoverTime + dt : 0;

		Graphics2D g = (Graphics2D) g2d.create();
		try {
			NeuUI.hints(g);
			// Hangs from the tab bar's hairline: square on top with no border of its own
			// there, rounded at the bottom left, open on the right where it meets the panel.
			float r = 10;
			Path2D.Float tab = new Path2D.Float();
			tab.moveTo(W, 0);
			tab.lineTo(0.5f, 0);
			tab.lineTo(0.5f, H - r);
			tab.quadTo(0.5f, H - 0.5f, r, H - 0.5f);
			tab.lineTo(W, H - 0.5f);
			tab.closePath();
			g.setColor(NeuUI.PANEL);
			g.fill(tab);
			if (hover > 0.01f) {
				g.setColor(NeuUI.withAlpha(Color.white, 0.08f * hover));
				g.fill(tab);
			}
			Path2D.Float outline = new Path2D.Float();
			outline.moveTo(0.5f, 0);
			outline.lineTo(0.5f, H - r);
			outline.quadTo(0.5f, H - 0.5f, r, H - 0.5f);
			outline.lineTo(W, H - 0.5f);
			g.setColor(NeuUI.mix(EDGE, NeuUI.HAIRLINE, hover));
			g.setStroke(new BasicStroke(1f));
			g.draw(outline);

			boolean open = panel.isPanelOpen();
			Icon icon = open ? (hover > 0.5f ? HIDE_HOVER : HIDE) : (hover > 0.5f ? SHOW_HOVER : SHOW);
			// Arrow on the outer side, the agent's brain beside it.
			icon.paintIcon(null, g, Math.round(5 + (14 - icon.getIconWidth()) / 2f),
					Math.round((H - icon.getIconHeight()) / 2f));
			Color accent = NeuUI.accent();
			if (brain == null || !accent.equals(brainColor)) {
				brainColor = accent;
				brain = new BrainIcon(18, accent);
			}
			brain.paintIcon(null, g, Math.round(21 + (20 - brain.getIconWidth()) / 2f),
					Math.round((H - brain.getIconHeight()) / 2f));
			drawTooltip(g, open);
		} finally {
			g.dispose();
		}
	}

	private void drawTooltip(Graphics2D g, boolean open) {
		if (hoverTime < 0.5f) {
			return;
		}
		String text = (open ? "Hide" : "Show") + " agent  (" + NeuUI.shortcut("I") + ")";
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		float w = fm.stringWidth(text) + 18;
		float h = 24;
		float x = -w - 6;
		float y = (H - h) / 2f;
		Composite base = g.getComposite();
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.min(1f, (hoverTime - 0.5f) / 0.12f)));
		g.setColor(new Color(0x0B0B0D));
		g.fill(new RoundRectangle2D.Float(x, y, w, h, 12, 12));
		g.setColor(NeuUI.HAIRLINE);
		g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1, h - 1, 12, 12));
		g.setColor(NeuUI.TEXT);
		g.drawString(text, x + 9, NeuUI.baseline(fm, y + h / 2f));
		g.setComposite(base);
	}

	@Override
	public void think(Float delta) {
		if (isHovered()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		pressed = button == ButtonType.LEFT && isHovered();
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (pressed && button == ButtonType.LEFT && isHovered()) {
			panel.togglePanel();
		}
		pressed = false;
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}
}
