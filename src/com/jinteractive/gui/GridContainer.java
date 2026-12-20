package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.util.ArrayList;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class GridContainer extends Display implements ContainerDisplay {
	private ArrayList<Display> children = new ArrayList<>();
	private int rows, cols;
	private float cellWidth, cellHeight;
	private float spacing = 10; // Space between cells

	public GridContainer(GraphicsPanel panel, Camera camera, int rows, int cols) {
		super(panel, camera, new Box());
		this.rows = rows;
		this.cols = cols;
		panel.addDisplay(this);
		focusable = false;
		movable = false;
		hoverable = false;
	}

	@Override
	public ArrayList<Display> getChildren() {
		return children;
	}

	@Override
	public ContainerDisplay add(Display newChild) {
		add(newChild, children.size());
		return this;
	}

	public void add(Display newChild, int index) {
		if (index < 0 || index >= rows * cols) {
			throw new IndexOutOfBoundsException("Index out of bounds for grid");
		}
		int row = index / cols;
		int col = index % cols;

		Vector2D offset = new Vector2D(col * cellWidth + spacing, row * cellHeight + spacing);
		if (newChild.getBorder() != null) {
			offset.x += newChild.getBorder().left;
			offset.y += newChild.getBorder().top;
		}

		newChild.setCamera(getCamera());
		if (!children.contains(newChild)) {
			children.add(newChild);
			newChild.tether(this);
		}
		newChild.tetherOffset = offset;
		if (!graphicsPanel.getDisplays().contains(newChild)) {
			graphicsPanel.addDisplay(newChild);
		}
		graphicsPanel.putAbove(newChild, this);
		resize();
	}

	@Override
	public void clearChildren() {
		for (Display d : children) {
			d.destroy();
		}
		children.clear();
	}

	@Override
	public void resize() {
		int oldH = bounds.getHeight();
		int oldW = bounds.getWidth();

		// Calculate cell dimensions based on number of rows and columns
		float totalWidth = getWidthAtIndex(cols);
		float totalHeight = getHeightAtIndex(rows);

		cellWidth = (totalWidth - spacing * (cols + 1)) / cols;
		cellHeight = (totalHeight - spacing * (rows + 1)) / rows;

		// Update child positions based on new cell dimensions
		for (int i = 0; i < children.size(); i++) {
			int row = i / cols;
			int col = i % cols;

			Display child = children.get(i);
			Vector2D offset = new Vector2D(col * cellWidth + spacing, row * cellHeight + spacing);
			if (child.getBorder() != null) {
				offset.x += child.getBorder().left;
				offset.y += child.getBorder().top;
			}
			child.tetherOffset = offset;
		}

		bounds.size.x = totalWidth;
		bounds.size.y = totalHeight;
	}

	@Override
	public boolean somethingVisible() {
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			if (!child.hidden) {
				return true;
			}
		}
		return false;
	}

	private float getWidthAtIndex(int index) {
		float sum = spacing;
		for (int i = 0; i < index && i < children.size(); i++) {
			Display child = children.get(i);
			if (!child.hidden) {
				float w = child.bounds.size.x + spacing;
				if (child.getBorder() != null) {
					w += child.getBorder().left + child.getBorder().right;
				}
				sum += w;
			}
		}
		return sum;
	}

	private float getHeightAtIndex(int index) {
		float sum = spacing;
		for (int i = 0; i < index && i < children.size(); i++) {
			Display child = children.get(i);
			if (!child.hidden) {
				float h = child.bounds.size.y + spacing;
				if (child.getBorder() != null) {
					h += child.getBorder().top + child.getBorder().bot;
				}
				sum += h;
			}
		}
		return sum;
	}

	@Override
	public void draw(Graphics2D g2d) {
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			child.clip = clip;
			child.updateTetherPosition();
		}
	}

	@Override
	public void think(Float delta) {
		if (moving) {
			for (int i = 0; i < children.size(); i++) {
				Display child = children.get(i);
				child.think(delta);
			}
		}

		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			graphicsPanel.putAbove(child, this);
			child.sleeping = sleeping;
			if (child.isDestroyed()) {
				children.remove(i);
			} else {
				graphicsPanel.addDisplay(child);
			}
		}
		resize();
	}

	@Override
	public void onFocus() {
		for (Display d : children) {
			d.onFocus();
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void destroy() {
		super.destroy();
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			if (child != null)
				child.destroy();
		}
		children.clear();
	}

	public static GridContainer wrap(Display target, int rows, int cols) {
		GridContainer grid = new GridContainer(target.graphicsPanel, target.getCamera(), rows, cols);
		grid.add(target);
		return grid;
	}
}