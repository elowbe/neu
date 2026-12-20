package com.neoloom.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Path2D;

import javax.swing.Icon;

/** Side-view brain with transparent folds that reveal the toggle background. */
public final class BrainIcon implements Icon {
	private static final double VIEW_SIZE = 660;
	private final int size;
	private final Color color;
	private final Shape brain;

	public BrainIcon(int size, Color color) {
		this.size = size;
		this.color = color;
		// Keep the fine channels visible at toolbar sizes.
		brain = createBrain((float) Math.max(15, 0.74 * VIEW_SIZE / size));
	}

	@Override
	public int getIconWidth() {
		return size;
	}

	@Override
	public int getIconHeight() {
		return size;
	}

	@Override
	public void paintIcon(Component c, Graphics graphics, int x, int y) {
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.translate(x, y);
			g.scale(size / VIEW_SIZE, size / VIEW_SIZE);
			g.translate(-25, 34);
			g.setColor(color);
			g.fill(brain);
		} finally {
			g.dispose();
		}
	}

	private static Shape createBrain(float gap) {
		Path2D.Double outline = new Path2D.Double();
		outline.moveTo(70, 179);
		outline.curveTo(51, 128, 112, 81, 148, 88);
		outline.curveTo(169, 39, 231, 30, 276, 50);
		outline.curveTo(307, 2, 397, 5, 421, 59);
		outline.curveTo(457, 28, 542, 55, 546, 108);
		outline.curveTo(598, 101, 642, 137, 641, 192);
		outline.curveTo(693, 204, 684, 285, 654, 302);
		outline.curveTo(670, 346, 639, 366, 618, 381);
		// Rounded cerebellum and tapered stem.
		outline.curveTo(611, 457, 546, 496, 468, 484);
		outline.quadTo(466, 541, 460, 565);
		outline.curveTo(457, 580, 421, 580, 416, 563);
		outline.quadTo(389, 472, 324, 429);
		outline.curveTo(300, 426, 281, 413, 271, 395);
		outline.curveTo(240, 416, 168, 406, 159, 339);
		outline.curveTo(128, 362, 51, 338, 74, 278);
		outline.curveTo(20, 264, 17, 196, 70, 179);
		outline.closePath();

		Path2D.Double folds = new Path2D.Double();
		folds.moveTo(159, 359);
		folds.curveTo(155, 318, 177, 296, 204, 288);
		folds.curveTo(181, 220, 239, 177, 305, 211);
		folds.curveTo(306, 150, 401, 143, 434, 189);
		folds.moveTo(165, 317);
		folds.curveTo(114, 296, 117, 233, 160, 214);
		folds.curveTo(133, 184, 159, 137, 210, 148);
		folds.curveTo(219, 109, 256, 103, 287, 119);

		folds.moveTo(275, 297);
		folds.curveTo(300, 327, 369, 331, 385, 261);
		folds.curveTo(420, 290, 483, 283, 488, 232);
		folds.curveTo(557, 235, 557, 126, 489, 121);
		folds.curveTo(473, 84, 406, 77, 375, 113);

		// Branches separating the lower lobe, cerebellum and stem.
		folds.moveTo(288, 419);
		folds.curveTo(365, 440, 393, 413, 410, 376);
		folds.curveTo(429, 402, 516, 416, 540, 359);
		folds.quadTo(548, 338, 552, 307);
		folds.moveTo(513, 304);
		folds.curveTo(564, 316, 601, 297, 598, 250);
		folds.moveTo(540, 359);
		folds.quadTo(583, 392, 639, 376);
		folds.moveTo(373, 420);
		folds.quadTo(413, 474, 490, 487);

		Area shape = new Area(outline);
		BasicStroke stroke = new BasicStroke(gap, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
		shape.subtract(new Area(stroke.createStrokedShape(folds)));
		return new Path2D.Double(shape);
	}
}
