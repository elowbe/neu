package com.neoloom.gui;

import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.callbacks.OptionalCallback;

public class NeoOptionsDisplay extends Display {
	public OptionalCallback callback;
	private List<String> options;
	private int selectedIndex = -1;
	private int padding = 10;
	private int optionHeight = 28;
	int initiated;

	public NeoOptionsDisplay(GraphicsPanel graphicsPanel, String[] options) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());
		font = NeuUI.bodyFont();
		
		this.setOptions(new ArrayList<>(List.of(options)));

		// Calculate the width and height of the options display
		int maxWidth = 0;
		for (String option : options) {
			int width = graphicsPanel.getFontMetrics(font).stringWidth(option) + padding * 2;
			if (width > maxWidth) {
				maxWidth = width;
			}
		}

	}

	public void draw(Graphics2D g2d) {

		Font saveFont = g2d.getFont();
		int hovered = getOptionIndexAt(getCamera().getWorldMouse());
		try {
			// Calculate the width and height of the options display
			int maxWidth = 0;
			g2d.setFont(font);
			for (String option : getOptions()) {
				int width = g2d.getFontMetrics().stringWidth(option) + padding * 2;
				if (width > maxWidth) {
					maxWidth = width;
				}
			}

			// Set bounds size
			bounds.size.x = maxWidth;
			bounds.size.y = getOptions().size() * optionHeight;

			for (int i = 0; i < getOptions().size(); i++) {
				NeuUI.optionRow(g2d, i * optionHeight, bounds.getWidth(), optionHeight, getOptions().get(i),
						i == getSelectedIndex(), hovered == i);
			}
		} finally {
			g2d.setFont(saveFont);
		}
		
	}

	@Override
	public void think(Float delta) {
		// Update logic if needed
		
		int hovered = getOptionIndexAt(getCamera().getWorldMouse());
		try {
			if (getOptions().get(hovered) != null && getOptions().get(hovered).trim().length() > 0) {
				graphicsPanel.setCustomCursor(graphicsPanel.getHand());
			}
		} catch (Exception e) {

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
					setSelectedIndex(index);
					if (callback != null) {
						callback.act(getOptions().get(index));
					}
				}

			}
		}
		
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

	public int getSelectedIndex() {
		return selectedIndex;
	}

	public void setSelectedIndex(int selectedIndex) {
		this.selectedIndex = selectedIndex;
	}

	public List<String> getOptions() {
		return options;
	}

	public void setOptions(List<String> options) {
		this.options = options;
	}

}