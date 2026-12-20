package com.jinteractive.gui;

import java.awt.Color;
import java.io.File;

import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class MenuButtonDisplay extends ButtonDisplay {
	public OptionsDisplay options;
	public boolean displayValue;
	public OptionCallback optCallback, myCallback = new OptionCallback() {
		public void onSelect(int selectedRow, String line) {
			if (displayValue) {
				// setText(line);
			}
			options.hidden = true;
			if (optCallback != null) {
				optCallback.onSelect(selectedRow, line);
			}
		}

	};;

	public MenuButtonDisplay(GraphicsPanel panel, Camera camera, String text, Color borderColor, Vector2D position,
			OptionsDisplay optionsDisplay) {
		super(panel, camera, text, borderColor, position);
		if (optionsDisplay != null) {
			optionsDisplay.tether(this);
			this.options = optionsDisplay;
			optionsDisplay.hideOnClick = true;
			optionsDisplay.hidden = true;
			optionsDisplay.movable = false;
			optionsDisplay.callback = myCallback;
		}
		keepOutline = true;

	}

	public MenuButtonDisplay(GraphicsPanel panel, Camera camera, String title, String text, Color borderColor,
			Vector2D position, OptionsDisplay optionsDisplay) {
		this(panel, camera, text, borderColor, position, optionsDisplay);
		super.title = title;
		setBorder(new TitledBorder("outline", title, this, Colors.gray, true, 2.5f, 3, 25));
		this.borderColor = borderColor;
		getBorder().setEnabled(true);
		getBorder().color = borderColor;
		getBorder().backgroundColor = Colors.black;
		getBorder().thickness = 4;
		getTitleBorder().drawBackground = true;
		keepOutline = true;
		getBorder().drawBackgroundBorder = true;
	}

	public MenuButtonDisplay(GraphicsPanel panel, Camera camera, String text, Color borderColor, Vector2D position,
			String[] options) {
		this(panel, camera, text, borderColor, position, new SpecializedOptionsDisplay(panel, camera, position, "", options));
		panel.addDisplay(this.options);
	}

	public MenuButtonDisplay(GraphicsPanel panel, Camera camera, String title, String text, Color borderColor,
			Vector2D position, String[] options) {
		this(panel, camera, title, text, borderColor, position,
				new SpecializedOptionsDisplay(panel, camera, position, "", options));
		panel.addDisplay(this.options);
	}

	public void think(Float delta) {
		// super.title = "asdsad";
		super.think(delta);
		if (options == null)
			return;
		
		getBorder().drawBackgroundBorder = false;
		// options.getBorder().color = new Color(35, 35, 35);
		options.clipBounds = false;
		options.getBorder().backgroundColor = Colors.black;
		options.getBorder().color = borderColor;
		options.tetherOffset.x = -options.getBorder().thickness * 2 - 8;
		options.tetherOffset.y = getBorder().getBounds().size.y - options.getBorder().thickness * 2 - 1
				- (getBorder() instanceof TitledBorder ? 35 : 0);
		if (options.getValue() != null && displayValue) {
			Object val = getValue();
			File fobj = new File(val.toString());
			if (fobj.exists()) {
				setText(fobj.getName());
			} else {
				setText(val);
			}

		}
		borderColor = Colors.gray;
		getBorder().setEnabled(false);
		clipBounds = false;
		options.elevation = 100;
	}

	public void action() {

		if (options != null) {
			options.hidden = false;
			graphicsPanel.bringToFront(options);
			options.takeFocus();
		}
	}

	public void collapse() {
		options.hidden = true;
	}

	public void setCallback(OptionCallback callback) {
		optCallback = callback;
	}

	public Object getValue() {
		return options != null ? options.getValue() : null;
	}

	private void setValue(int row) {
		options.selectRow(row);
		if (displayValue) {
			setText(options.getSelectedRowText());
		}
	}

	private void setValue(String row) {
		options.setValue(row);
		super.setValue(row);

		if (displayValue) {
			setText(row);
		}
	}

	public void setValue(Object obj) {
		if (obj instanceof Number) {
			setValue(((Number) obj).intValue());
		} else {
			setValue(obj.toString());
		}
	}
}
