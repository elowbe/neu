package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Stack;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Console;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class NumberInputDisplay extends InputDisplay {
	public boolean isInteger;

	public NumberInputDisplay(GraphicsPanel panel, Camera camera, String title, Vector2D position, int minimumColumns,
			int minimumLines) {
		super(panel, camera, title, position, minimumColumns, minimumLines);
		legalCharacters = "0123456789eE.\n-";
		setText(0);
	}

	public NumberInputDisplay(Display parent, String title, int columns, int lines) {
		super(parent.graphicsPanel, parent.getCamera(), title, new Vector2D(), columns, lines);

		legalCharacters = "0123456789eE.\n-";
		setText(0);
	}

	public void setValue(double value) {
		if (isInteger) {
			super.setValue("" + (int) value);
		} else {
			super.setValue("" + value);
		}
	}

	public Object getValue() {
		if (getText().length() == 0)
			return 0;
		if (isInteger) {
			try {
				return (int) Math.round(Double.valueOf(getText()));
			} catch (Exception e) {
				return 0;
			}
		}
		try {
			return (double) Double.valueOf(getText());
		} catch (Exception e) {
			return 0;
		}
	}

	@Override
	public void type(char c) {
		// TODO Auto-generated method stub
		if (c == '.' && getLine(getCursorPosition(cursor)[1]).contains(".")
				|| c == '-' && getLine(getCursorPosition(cursor)[1]).contains("-"))
			return;
		super.type(c);
	}
}