package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class CloseButton extends ButtonDisplay {
	private final static Color closeButtonColor = new Color(158, 40, 53);
	public Display parent;
	public Vector2D offset = new Vector2D();
	public CloseButton(GraphicsPanel panel, Display parent) {
		super(panel, parent.getCamera(), "X", closeButtonColor, new Vector2D());

		this.parent = parent;
		tether(parent);
		tetherOffset = new Vector2D();
		// closeButton.visible = false;
		getBorder("outline").color = new Color(0, 0, 0, 0);
		Border border = new Border("white-outline", this, Color.white, true,2, 12, 12);
		border.backgroundColor = new Color(0, 0, 0, 0);
		addBorder(border);
	}

	@Override
	public void action() {
		parent.destroy();
	}

	public void draw(Graphics2D g2d) {
		tetherOffset = new Vector2D(parent.bounds.size.x + offset.x, -bounds.size.y / 2 + offset.y);

		super.draw(g2d);
	}
}
