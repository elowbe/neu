package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.Column;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class MenuBarDisplay extends Row {
	public int height = 12;
	float y;
	public Color color = NeoTheme.BACKGROUND;

	public MenuBarDisplay(GraphicsPanel panel, Camera camera, float y) {
		super(panel, camera);
		this.y = y;

	}

	@Override
	public void draw(Graphics2D g2d) {
		height = 50;
		if (getTether() == null) {
			bounds.position.set(-graphicsPanel.getWidth() / 2, -graphicsPanel.getHeight() / 2 + y);
			g2d.setColor(color);
			g2d.fillRoundRect(0, 0, graphicsPanel.getWidth(), height + 1, 12, 12);
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(0, 0, graphicsPanel.getWidth(), height + 1, 12, 12);
		} else if (getTether() instanceof Column) {
			g2d.setColor(color);
			y = 25;
			yOffset = 3;
			xOffset = 2;
			resize();
			bounds.position.set(-getTether().bounds.getWidth() / 2 + 8, -getTether().bounds.getHeight() / 2 + y);
			g2d.setColor(color);
			g2d.fillRoundRect(6, 0, getTether().bounds.getWidth() - 10, height + 1, 12, 12);
			//g2d.fillRect(2, height / 2, getTether().bounds.getWidth() - 4, height / 2 + 4);
		//	g2d.drawRect(2, height / 2, getTether().bounds.getWidth() - 4, height / 2 + 4);

			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(6, 0, getTether().bounds.getWidth() - 10, height + 1, 12, 12);
		}
		// TODO Auto-generated method stub

		super.draw(g2d);
	}

	@Override
	public void updateTetherPosition() {
		super.updateTetherPosition();
		/*
		 * // TODO Auto-generated method stub if (getTether() != null) {
		 * 
		 * if (getTether().getTether() != this) { // getTether().updateTetherPosition();
		 * } if (Math.random() < .1 && aboveTimer > 0) { aboveTimer--;
		 * graphicsPanel.addDisplay(getTether()); graphicsPanel.putAbove(this,
		 * getTether()); } transparency = getTether().transparency; Vector2D pos =
		 * getTether().bounds.position.add(new Vector2D(0, y)); if (tetherNudge != null)
		 * { // pos = pos.add(tetherNudge); } bounds.position = pos; if
		 * (getScrollVector() != null && !scrollLock) { // bounds.position =
		 * bounds.position.add(getTether().getScrollVector()); if (getBorder() != null)
		 * { // bounds.position = bounds.position.sub(new Vector2D(getBorder().left, //
		 * getBorder().right));
		 * 
		 * } } if (getBorder() != null && getBorder().isEnabled() && (getBorder()
		 * instanceof TitledBorder && ((TitledBorder) getBorder()).getTitle().length() >
		 * 0)) { // bounds.position.y += MonoDisplay.getFullCellHeight() + 7; } visible
		 * = getTether().visible && !hidden && !getTether().hidden; sleeping =
		 * getTether().sleeping; setCamera(getTether().getCamera()); if
		 * (getTether().destroyed) { destroy(); } }
		 */
	}

	@Override
	public boolean onScreen() {
		// TODO Auto-generated method stub
		return true;
	}

}
