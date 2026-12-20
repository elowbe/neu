package com.jinteractive.gui.neo;

import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.OptionalCallback;

public class MenuButtonOptionsDisplay extends Display {
	public OptionalCallback callback;
	private MenuBarButtonDisplay menuButton;
	protected List<String> options;
	private int selectedIndex = -1;
	private int padding = 5;
	private int optionHeight = 18;
	int initiated;

	public MenuButtonOptionsDisplay(MenuBarButtonDisplay menuButton, String[] options, Font font,  OptionalCallback callback) {
		super(menuButton.graphicsPanel, menuButton.getCamera(), new Box());
		this.font = font;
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

	public void draw(Graphics2D g2d) {
		elevation = 1;
		bounds.position.x = menuButton.bounds.position.x;
		bounds.position.y = menuButton.bounds.getY() + menuButton.bounds.getHeight() + 1;
		Font saveFont = g2d.getFont();
		int hovered = getOptionIndexAt(getCamera().getWorldMouse());
		try {
			// Calculate the width and height of the options display
			int maxWidth = 0;
			g2d.setFont(font);
			for (String option : options) {
				int width = g2d.getFontMetrics().stringWidth(option) + padding * 2;
				if (width > maxWidth) {
					maxWidth = width;
				}
			}

			// Set bounds size
			bounds.size.x = Math.max(maxWidth, menuButton.bounds.size.x);
			bounds.size.y = options.size() * optionHeight;

			// Draw background
			g2d.setColor(NeoTheme.PANEL);
			g2d.fillRect(0, -2, (int) bounds.getWidth(), (int) bounds.getHeight() / 2);
			g2d.fillRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8, 8);

			// Draw border
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8, 8);

			// Draw options
			for (int i = 0; i < options.size(); i++) {
				int y = i * optionHeight;
				if (i == selectedIndex || hovered == i) {
					g2d.setColor(NeoTheme.ACCENT);
					g2d.fillRoundRect(0, y, (int) bounds.getWidth(), optionHeight, 8, 8);
					g2d.setColor(NeoTheme.BACKGROUND);
					g2d.drawString(options.get(i), padding, y + optionHeight - g2d.getFontMetrics().getDescent());
				} else {
					g2d.setColor(NeoTheme.TEXT);
					g2d.drawString(options.get(i), padding, y + optionHeight - g2d.getFontMetrics().getDescent() );
				}

			}
		} finally {
			g2d.setFont(saveFont);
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
		bounds.position.y = menuButton.bounds.getY() + menuButton.bounds.getHeight() + 1;

		if (isHovered()) {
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
			int relativeY = (int) (trueMouse.y - bounds.getY());
			return relativeY / optionHeight;
		}
		return -1;
	}

	@Override
	public boolean onScreen() {
		// TODO Auto-generated method stub
		return true;
	}

}
