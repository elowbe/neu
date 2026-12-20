package com.jinteractive.gui.keyboard;

import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Callback;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.WindowDisplay;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class KeyboardDisplay extends WindowDisplay {
	String[][] rows = { { "undo", "redo", },
			{ "del  ","1!", "2@", "3#", "4$", "5%", "6^", "7&", "8*", "9(", "0)", "-_", "+=", "del  " },
			{ "tab  ", "qQ", "wW", "eE", "rR", "tT", "  ", "yY", "uU", "iI", "oO", "pP", "{]", "}]", "|\\" },
			{ "enter", "aA", "sS", "dD", "fF", "gG", "  ", "hH",  "jJ", "kK", "lL", ";:", "'\"", "enter" },
			{ "shift", "zZ", "xX", "cC", "vV", "bB", "  ", "nN", "mM", ",<", ".>", "/?", "  ", "shift" } };

	public int state;

	public KeyboardDisplay(GraphicsPanel panel, Camera camera, Vector2D position) {
		super(panel, camera, position, "");
		visible = false;
		hidden = true;
		add(new SpaceDisplay(panel, camera, new Box(0, 0, 1, 15)));
		for (int rowNum = 0; rowNum < rows.length; rowNum++) {
			Row row = new Row(panel, camera);
			row.spacing = 6;
			for (int i = 0; i < rows[rowNum].length; i++) {
				KeyDisplay display = new KeyDisplay(this, rows[rowNum][i]);
				row.add(display);
			}
			add(row);
		}
		focusable = false;
		spacing = 6;
		getBorder().setEnabled(false);
		WindowDisplay self = this;
		

	}

	boolean homed;

	public void think(Float delta) {
		// TODO Auto-generated method stub
		super.think(delta);
		Vector2D mouse = getCamera().getWorldMouse();
		boolean inBounds = bounds.contains(mouse) || (getBorder() != null && getBorder().getBounds().contains(mouse));
		hoverable = false;
	}

	@Override
	public void paint(Graphics2D g2d) {
		// TODO Auto-generated method stub
		super.paint(g2d);

		if(!homed) {
			bounds.position = new Vector2D(-bounds.getWidth()/2, (graphicsPanel.getHeight()/2 -bounds.getHeight()*1.5f) - 10);

			homed = true;
			visible = false;
		}
		
	}

}
