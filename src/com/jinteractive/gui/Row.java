package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayList;

import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class Row extends Display implements ContainerDisplay {
	public enum Alignment {
		LEFT, CENTER, RIGHT
	}

	public ArrayList<Display> children = new ArrayList<Display>();
	public float spacing = 15;
	String title;
	float scroll;
	public Alignment alignment = Alignment.LEFT;

	public Row(GraphicsPanel panel, Camera camera) {
		super(panel, camera, new Box());
		panel.addDisplay(this);
		focusable = false;
		movable = false;
		hoverable = false;

		setBorder(new TitledBorder("outline", "", this, new Color(0, 0, 0, 0), true, 2, 0, 0));
		getBorder().backgroundColor = new Color(0, 0, 0, 0);
	}

	public Row(GraphicsPanel panel, Camera camera, Vector2D position) {
		super(panel, camera, new Box(position, new Vector2D(0, 0)));
		panel.addDisplay(this);
		focusable = false;
		movable = false;
		hoverable = false;

		setBorder(new TitledBorder("outline", "", this, new Color(0, 0, 0, 0), true, 2, 0, 0));
		getBorder().backgroundColor = new Color(0, 0, 0, 0);
	}

	public Row(GraphicsPanel panel, Camera camera, String title, Vector2D position) {
		this(panel, camera, position);
		setBorder(new TitledBorder("outline", "", this, new Color(0, 0, 0, 0), true, 2, 0, 0));
		getBorder().backgroundColor = new Color(0, 0, 0, 255);
		focusable = false;
		movable = false;
		hoverable = false;

	}

	public Row(GraphicsPanel panel, Camera camera, String title) {
		this(panel, camera);
		setBorder(new TitledBorder("outline", "", this, new Color(0, 0, 0, 0), true, 2, 0, 0));
		getBorder().backgroundColor = new Color(0, 0, 0, 255);
		focusable = false;
		movable = false;
		hoverable = false;
	}

	public ContainerDisplay add(Display newChild) {
		add(newChild, children.size());
		return this;
	}

	public static Row wrap(Display target) {
		Row row = new Row(target.graphicsPanel, target.getCamera());
		row.add(target);
		return row;
	}

	public static Row wrap(Display target, int padding) {
		Row row = new Row(target.graphicsPanel, target.getCamera());
		row.getBorder().set(padding, padding);
		row.add(target);
		return row;
	}

	public Row setAlignment(Alignment alignment) {
		this.alignment = alignment;
		resize();
		return this;
	}

	public Row alignLeft() {
		return setAlignment(Alignment.LEFT);
	}

	public Row alignCenter() {
		return setAlignment(Alignment.CENTER);
	}

	public Row alignRight() {
		return setAlignment(Alignment.RIGHT);
	}

	public Row setMinWidth(float minWidth) {
		this.minimumWidth = minWidth;
		resize();
		return this;
	}

	public Row setMaxWidth(float maxWidth) {
		this.maximumWidth = maxWidth;
		resize();
		return this;
	}

	public Row setWidth(float minWidth, float maxWidth) {
		this.minimumWidth = minWidth;
		this.maximumWidth = maxWidth;
		resize();
		return this;
	}

	public void add(Display newChild, int index) {
		Vector2D offset = new Vector2D(getWidthAtIndex(index), 0);
		if (newChild.getBorder() != null) {
			offset.y += newChild.getBorder().bot;
		}
		offset.y += 15;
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
		// graphicsPanel.bringToFront(newChild);
		resize();
	}

	public boolean somethingVisible() {
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			if (child.hidden == false) {
				return true;
			}
		}
		return false;
	}

	public float minimumWidth = -1;
	public float maximumWidth = -1;
	public float yOffset, xOffset;

	public void resize() {
		int oldH = bounds.getHeight();
		int oldW = bounds.getWidth();
		float desiredWidth = getWidthAtIndex(children.size());

		// Apply minimum width constraint if set (>= 0)
		if (minimumWidth >= 0) {
			desiredWidth = Math.max(desiredWidth, minimumWidth);
		}

		// Apply maximum width constraint if set (>= 0)
		if (maximumWidth >= 0) {
			desiredWidth = Math.min(desiredWidth, maximumWidth);
		}

		bounds.size.x = desiredWidth;
		bounds.size.y = getMaxHeight();

		float contentWidth = getWidthAtIndex(children.size());
		float alignmentOffset = 0;

		if (alignment == Alignment.CENTER) {
			alignmentOffset = (bounds.size.x - contentWidth) / 2;
		} else if (alignment == Alignment.RIGHT) {
			alignmentOffset = bounds.size.x - contentWidth;
		}

		// if (bounds.getWidth() != oldW || bounds.getHeight() != oldH) {
		for (int i = 0; i < children.size(); i++) {
			int offset = 0;
			Display child = children.get(i);
			if (child.getBorder() != null) {
				offset += child.getBorder().left;
			}
			if (child != null & child.tetherOffset != null) {
				child.tetherOffset.x = alignmentOffset + getWidthAtIndex(i) + offset + xOffset + child.leftPadding;
				child.tetherOffset.y = yOffset
						+ (child.getBorder() instanceof TitledBorder ? child.getBorder().top : -1) + child.topPadding
						+ bottomAlignOffset(child);
			}
		}
		// }
	}

	/**
	 * Unlabeled Neo controls (buttons and the like) sit at the bottom of the row, so their boxes line up with
	 * the boxes of labeled siblings instead of with those siblings' labels.
	 */
	private float bottomAlignOffset(Display child) {
		if (!(child.getBorder() instanceof LabelBorder border) || !border.getTitle().isEmpty()) {
			return 0;
		}
		return Math.max(0, bounds.size.y - border.getBounds().getHeight());
	}

	public float getWidthAtIndex(int index) {
		float sum = spacing;
		for (int i = 0; i < index && i < children.size(); i++) {
			Display child = children.get(i);

			if (child.hidden)
				continue;
			if (child.isDestroyed()) {
				continue;
			}
			float w = children.get(i).bounds.size.x;
			if (child instanceof Column) {
				Column c = (Column) child;
				
			} else {
				if (child.getBorder() != null) {
					w = child.getBorder().getBounds().size.x;
				}
			}
			w += spacing;

			if (children.get(i).getBorder() != null) {
				w += children.get(i).getBorder().left + children.get(i).getBorder().right;
			}
			sum += w;
		}
		return sum;
	}

	public float getMaxHeight() {
		float max = 0;

		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			if (child.hidden)
				continue;
			if (child.isDestroyed()) {
				continue;
			}
			if (child instanceof SpaceDisplay)
				continue;
			float h = 0;
			if (child.getBorder() != null) {
				h = child.getBorder().getBounds().getHeight();
			} else {
				h = child.bounds.size.y;
			}
			if (h > max) {
				max = h;
			}
		}
		return max;
	}

	public void draw(Graphics2D g2d) {
		resize();
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			child.clip = clip;
			child.updateTetherPosition();

		}
		// g2d.setColor(Color.cyan);
		// g2d.drawRect(0, 0, bounds.getWidth(), bounds.getHeight());
	}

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
		//
	}

	public void onFocus() {
		for (Display d : children) {
			// graphicsPanel.putAbove(d, this);
			d.onFocus();
		}
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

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

	public void setCamera(Camera camera) {
		super.setCamera(camera);
		if (children != null) {
			for (int i = 0; i < children.size(); i++) {
				Display child = children.get(i);
				if (child != null)
					child.setCamera(camera);
			}
		}
	}

	public void clearChildren() {
		for (int i = 0; i < children.size(); i++) {
			Display d = children.get(i);
			d.destroy();
		}
		children.clear();
	}

	@Override
	public ArrayList<Display> getChildren() {
		// TODO Auto-generated method stub
		return children;
	}

}