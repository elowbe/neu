package com.neoloom.gui;

import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.callbacks.ButtonCallback;
import com.neoloom.main.Neu;

public class NeoButtonDisplay extends Display {
	private static final long serialVersionUID = 1L;
	String label;
	public ButtonCallback callback;
	/** Filled accent instead of glass: the action the surrounding dialog is for. */
	public boolean primary;
	private float hover;
	private long lastFrameNanos;

	public NeoButtonDisplay(GraphicsPanel graphicsPanel, String label) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		font = Neu.font_small;
		this.label = label;
		
	}

	@Override
	public void draw(Graphics2D g2d) {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		hover = NeuUI.damp(hover, isHovered() && isEnabled() ? 1f : 0f, 22f, dt);

		Graphics2D g = (Graphics2D) g2d.create();
		try {
			NeuUI.hints(g);
			g.setFont(NeuUI.buttonFont());
			int width = Math.max(84, g.getFontMetrics().stringWidth(label) + 32);
			int height = 34;
			bounds.size.x = width;
			bounds.size.y = height;
			NeuUI.button(g, new java.awt.Rectangle(0, 0, width, height), label, null,
					primary ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY, hover, isEnabled());
		} finally {
			g.dispose();
		}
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

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			if (callback != null) {
				callback.act();
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub

	}

}
