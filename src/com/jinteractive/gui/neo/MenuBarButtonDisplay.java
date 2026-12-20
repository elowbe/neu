package com.jinteractive.gui.neo;

import java.awt.Font;
import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.OptionalCallback;

public class MenuBarButtonDisplay extends Display {
	private static final long serialVersionUID = 1L;
	MenuBarDisplay menuBar;
	String label;
	public MenuButtonOptionsDisplay menuOptions;

	public MenuBarButtonDisplay(MenuBarDisplay menuBar, String label, Font font) {
		super(menuBar.graphicsPanel, menuBar.getCamera(), new Box(0, 0, 1, 1));
		this.label = label;
		this.menuBar = menuBar;
		this.font = font;
		menuBar.add(this);
	}
	/**
	 * Constructor that automatically creates MenuButtonOptionsDisplay with options and callback
	 * @param menuBar The menu bar this button belongs to
	 * @param label The text label for the button
	 * @param font The font to use for rendering
	 * @param options Array of option strings for the dropdown menu
	 * @param callback The callback to execute when an option is selected
	 */
	public MenuBarButtonDisplay(MenuBarDisplay menuBar, String label, Font font, String[] options, OptionalCallback callback) {
		super(menuBar.graphicsPanel, menuBar.getCamera(), new Box(0, 0, 1, 1));
		this.label = label;
		this.menuBar = menuBar;
		this.font = font;
		menuBar.add(this);
		
		// Automatically create the menu options display
		this.menuOptions = new MenuButtonOptionsDisplay(this, options, font, callback);
	}
	public void setMenuOptions(MenuButtonOptionsDisplay newOptions) {
		this.menuOptions = newOptions;
	}

	@Override
	public void draw(Graphics2D g2d) {
		// TODO Auto-generated method stub\
		Font saveFont = g2d.getFont();
		g2d.setFont(font);
		int padding = 3;
		int width = g2d.getFontMetrics().stringWidth(label) + padding * 2;
		int height = g2d.getFontMetrics().getHeight();
		bounds.size.x = width;
		bounds.size.y = height;
		g2d.setColor(menuBar.color);
		boolean hovered = isHovered() && menuOptions != null;
		hovered |= menuOptions != null && menuOptions.visible;
		if (hovered) {
			g2d.setColor(NeoTheme.ACCENT);
		}

		g2d.fillRoundRect(0, 0, width, height, 8, 8);
		if (menuOptions == null) {
			g2d.setColor(NeoTheme.DIM);
		}else {
			g2d.setColor(NeoTheme.TEXT);
		}
		if (hovered) {
			g2d.setColor(NeoTheme.BACKGROUND);
		}
		g2d.drawString(label, padding, height - g2d.getFontMetrics().getDescent());
		g2d.setFont(saveFont);
	}

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		if (isHovered() && menuOptions != null && isEnabled()) {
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

		if (isHovered() && button == ButtonType.LEFT) {
			if (menuOptions != null) {
				menuOptions.visible = true;
				graphicsPanel.addDisplay(menuOptions);
				menuOptions.bounds.position.x = bounds.position.x;
				menuOptions.bounds.position.y = bounds.getY() + bounds.getHeight() + 1;
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub

	}

}
