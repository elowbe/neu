package com.neoloom.gui;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.callbacks.FileCallback;

public class NeoDirectoryExplorer extends Display {
	public FileCallback callback;
	private List<String> items;
	private int selectedIndex = -1;
	private int padding = 10;
	private int itemHeight = 28;
	public File currentDirectory;
	public float minWidth;
	public float minHeight;
	private int numRows;
	private int scrollOffset = 0;

	public NeoDirectoryExplorer(GraphicsPanel graphicsPanel, String initialDirectory, int numRows) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());
		this.currentDirectory = new File(initialDirectory);
		this.numRows = numRows;
		updateFileList();
		font = NeuUI.bodyFont();
	}
	public void setDirectory(File dir) {
		if(dir.exists() && dir.isDirectory()) {
			currentDirectory = dir;
		}
		selectedIndex = -1;
		updateFileList();
	}
	public void updateFileList() {
		items = new ArrayList<>();
		selectedIndex = -1;
		// items.add("..."); // Add parent directory option
		File[] files = currentDirectory.listFiles();
		if (files != null) {
			Arrays.sort(files);
			for (File file : files) {
				items.add(file.getName() + (file.isDirectory() ? "/" : ""));
			}
		}
		scrollOffset = 0; // Reset scroll offset when updating the list
	}

	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		Stroke saveStroke = g2d.getStroke();
		int hovered = getItemIndexAt(getCamera().getWorldMouse());
		try {
			// Calculate the width and height of the file explorer
			int maxWidth = 0;
			g2d.setFont(font);
			for (int i = 0; i < items.size(); i++) {
				String item = items.get(i);
				int width = g2d.getFontMetrics().stringWidth(item) + padding * 2;
				if (width > maxWidth) {
					maxWidth = width;
				}
			}

			// Set bounds size
			bounds.size.x = Math.max(minWidth, maxWidth);
			bounds.size.y = Math.max(minHeight, (numRows + 1) * itemHeight); // +1 for the ellipsis row

			NeuUI.optionRow(g2d, 0, bounds.getWidth(), itemHeight, "..", false, hovered == -1 && isHovered());
			int displayedItems = Math.min(numRows, items.size() - scrollOffset);
			for (int i = 0; i < displayedItems; i++) {
				int index = i + scrollOffset;
				NeuUI.optionRow(g2d, (i + 1) * itemHeight, bounds.getWidth(), itemHeight, items.get(index),
						index == selectedIndex, hovered == index);
			}
		} finally {
			g2d.setFont(saveFont);
			g2d.setStroke(saveStroke);
		}
	}

	@Override
	public void think(Float delta) {
		int hovered = getItemIndexAt(getCamera().getWorldMouse());
		try {
			if (isHovered()) {
				graphicsPanel.setCustomCursor(graphicsPanel.getHand());
			}
		} catch (Exception e) {
			// Handle exception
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
		if (isHovered()) {
			if (button == ButtonType.LEFT) {
				int index = getItemIndexAt(getCamera().getWorldMouse());
				if (index >= items.size()) return;
				if (index != -1) {
					selectedIndex = index;
					String selectedItem = items.get(index);

					File selectedFile = new File(currentDirectory, selectedItem);
					if (selectedFile.isDirectory()) {
						currentDirectory = selectedFile;
						updateFileList();
					} else {
						if (callback != null) {
							callback.onFileSelected(selectedFile.getAbsolutePath());
						}
					}

				} else {
					// Go up one directory
					File parent = currentDirectory.getParentFile();
					if (parent != null) {
						currentDirectory = parent;
						updateFileList();
					}
				}
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (isHovered()) {
			scrollOffset = Math.max(0, Math.min(items.size() - numRows, scrollOffset - amount));
		}
	}

	private int getItemIndexAt(Vector2D mouse) {
		Vector2D trueMouse = getCamera().getWorldMouse();
		if (bounds.contains(trueMouse)) {
			int relativeY = (int) (trueMouse.y - bounds.getY());
			int rowIndex = relativeY / itemHeight - 1; // -1 to account for the ellipsis row
			if (rowIndex >= 0 && rowIndex < numRows) {
				return scrollOffset + rowIndex;
			} else if (rowIndex == -1) {
				return -1; // Ellipsis row
			}
		}
		return -1;
	}

	@Override
	public boolean onScreen() {
		return true;
	}
}