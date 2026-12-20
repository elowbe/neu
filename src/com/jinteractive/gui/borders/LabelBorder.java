package com.jinteractive.gui.borders;

import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.MonoDisplay;
import com.jinteractive.gui.neo.NeoTheme;

/**
 * The field label shared by all Neo controls: bold uppercase text above the control. It keeps the
 * TitledBorder geometry so Rows and Columns reserve the same space for it, and its bounds cover the
 * label and the control rather than spilling below the control.
 */
public class LabelBorder extends TitledBorder {
	/** Whether the border also draws the control's outline; controls that paint their own box leave this off. */
	public boolean drawBox;

	public LabelBorder(Display display, String title) {
		this(display, title, new Color(0, 0, 0, 0), false);
	}

	public LabelBorder(Display display, String title, Color color, boolean drawBox) {
		// A drawn box sits one pixel outside the display, so it needs one more pixel of padding than an
		// invisible one for both kinds of control to line up inside a Row.
		super("outline", title, display, color, true, 2, drawBox ? 3 : 2, drawBox ? 3 : 2);
		this.drawBox = drawBox;
		// Display.mouseDown starts a drag whenever a border is under the mouse; labeled controls sit in a
		// layout and must never follow the cursor.
		display.movable = false;
		drawBackground = false;
		if (!drawBox) {
			backgroundColor = null;
		}
	}

	/**
	 * Installs or updates the label on a display; safe to call every frame. Unlabeled controls get an empty one
	 * too, so they keep the same padding and line up with labeled ones. Leaves other border types alone.
	 */
	public static void apply(Display display, String label) {
		if (display.getBorder() instanceof LabelBorder border) {
			border.setTitle(label);
		} else if (display.getBorder() == null) {
			display.setBorder(new LabelBorder(display, label));
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		if (!isEnabled()) {
			return;
		}
		if (drawBox) {
			drawOutline(g2d);
		}
		if (!title.isEmpty()) {
			int x = (int) (display.bounds.position.x - left + thickness + 2);
			int boxTop = (int) (display.bounds.position.y - top + (drawBox ? thickness : top));
			g2d.setColor(display.isEnabled() ? titleColor : NeoTheme.DIM);
			// drawLabel offsets the baseline by +5; this puts it 4px above the box.
			drawLabel(g2d, title, x, boxTop - 9);
		}
	}

	@Override
	public Box getBounds() {
		if (title.isEmpty()) {
			return getRect();
		}
		Box rect = getRect();
		float space = labelSpace();
		float width = Math.max(rect.size.x, MonoDisplay.getFullCellWidth() * title.length() + left + right);
		return new Box(rect.position.x, rect.position.y - space + 3, width, rect.size.y + space);
	}

	/** Vertical space reserved above the control, matching Display's tether offset for titled borders. */
	public static float labelSpace() {
		return MonoDisplay.getFullCellHeight() + 10;
	}
}
