package com.neoloom.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.callbacks.OptionalCallback;
import com.neoloom.main.Neu;

public class MenuButtonOptionsDisplay extends Display {
	public OptionalCallback callback;
	private MenuButtonDisplay menuButton;
	protected List<String> options;
	private int selectedIndex = -1;
	private static final int INSET = 5;
	private int padding = 16;
	private int optionHeight = 28;
	private long lastDrawNanos;
	private long openedNanos;
	private float openProgress;
	private float highlightY = -1f;
	int initiated;

	public MenuButtonOptionsDisplay(MenuButtonDisplay menuButton, String[] options, OptionalCallback callback) {
		super(menuButton.graphicsPanel, menuButton.getCamera(), new Box());
		font = Neu.font_small;
		this.menuButton = menuButton;
		menuButton.setMenuOptions(this);
		this.callback = callback;
		this.options = new ArrayList<>(List.of(options));

		// Calculate the width and height of the options display
		int maxWidth = 0;
		for (String option : options) {
			int width = menuButton.graphicsPanel.getFontMetrics(font).stringWidth(option) + padding * 2;
			if (width > maxWidth) {
				maxWidth = width;
			}
		}

	}

	/** Updates dynamic entries before either menu presentation opens. */
	public void refreshOptions() { }

	@Override
	public void tick(float delta) {
		super.tick(delta);
		refreshOptions();
	}

	public void draw(Graphics2D g2d) {
		elevation = 1;
		bounds.position.x = menuButton.bounds.position.x;
		bounds.position.y = menuButton.bounds.getY() + menuButton.bounds.getHeight() + 4;
		long now = System.nanoTime();
		// A gap in drawing means the menu was closed in between: replay the entrance
		if (now - lastDrawNanos > 150_000_000L) {
			openProgress = 0f;
			highlightY = -1f;
			openedNanos = now;
		}
		float dt = lastDrawNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastDrawNanos) / 1e9f);
		lastDrawNanos = now;
		openProgress = Math.min(1f, openProgress + dt / 0.14f);
		float eased = NeuUI.easeOutCubic(openProgress);
		int hovered = getOptionIndexAt(getCamera().getWorldMouse());

		Graphics2D g = (Graphics2D) g2d.create();
		try {
			NeuUI.hints(g);
			g.setFont(font);
			java.awt.FontMetrics metrics = g.getFontMetrics();
			int maxWidth = 0;
			for (String option : options) {
				maxWidth = Math.max(maxWidth, metrics.stringWidth(option) + padding * 2);
			}
			bounds.size.x = Math.max(Math.max(maxWidth, menuButton.bounds.size.x), 180);
			bounds.size.y = options.size() * optionHeight + INSET * 2;

			java.awt.Rectangle panel = new java.awt.Rectangle(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight());
			NeuUI.popIn(g, panel, eased);
			NeuUI.popup(g, panel);

			// Highlight glides between rows, like the spotlight selection
			int active = selectedIndex >= 0 ? selectedIndex : hovered;
			if (active >= 0 && active < options.size() && !options.get(active).isEmpty()) {
				float target = INSET + active * optionHeight;
				highlightY = highlightY < 0 ? target : NeuUI.damp(highlightY, target, 30f, dt);
				NeuUI.selection(g, new java.awt.geom.Rectangle2D.Float(INSET, highlightY, panel.width - INSET * 2,
						optionHeight), 1f, false);
			} else {
				highlightY = -1f;
			}

			for (int i = 0; i < options.size(); i++) {
				int y = INSET + i * optionHeight;
				String option = options.get(i);
				if (option.isEmpty()) {
					NeuUI.divider(g, INSET + 8, y + optionHeight / 2, panel.width - (INSET + 8) * 2);
					continue;
				}
				// Rows settle in a few milliseconds apart
				float appear = NeuUI.easeOutCubic(((now - openedNanos) / 1e9f - i * 0.012f) / 0.12f);
				g.setColor(NeuUI.withAlpha(i == active ? Color.white : NeuUI.TEXT, appear));
				g.drawString(option, padding + 2 * (1f - appear), NeuUI.baseline(metrics, y + optionHeight / 2f));
			}
		} finally {
			g.dispose();
		}
		if (initiated == 8) {
			visible = false;
			initiated++;
		} else {
			initiated++;
		}
	}

	@Override
	public void think(Float delta) {
		// Update logic if needed
		bounds.position.x = menuButton.bounds.position.x;
		bounds.position.y = menuButton.bounds.getY() + menuButton.bounds.getHeight() + 4;

		if (isHovered() && getOptionIndexAt(getCamera().getWorldMouse()) >= 0) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}

	}

	@Override
	public void onFocus() {
		// Handle focus if needed
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// Handle mouse up if needed
		if (isHovered()) {
			if (button == ButtonType.LEFT) {
				int index = getOptionIndexAt(getCamera().getWorldMouse());
				if (index != -1) {
					selectedIndex = index;
					if (callback != null) {
						callback.act(options.get(index));
					}
				}

			}
			visible = false;
		} else if (menuButton.isHovered() == false) {
			visible = false;
		}
		selectedIndex = -1;
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// Handle scrolling if needed
	}

	private int getOptionIndexAt(Vector2D mouse) {
		Vector2D trueMouse = getCamera().getWorldMouse();
		if (bounds.contains(trueMouse)) {
			int relativeY = (int) (trueMouse.y - bounds.getY()) - INSET;
			int index = relativeY < 0 ? -1 : relativeY / optionHeight;
			return index >= 0 && index < options.size() && !options.get(index).isEmpty() ? index : -1;
		}
		return -1;
	}

	@Override
	public boolean onScreen() {
		// TODO Auto-generated method stub
		return true;
	}

}