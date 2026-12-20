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
import java.io.FileNotFoundException;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;

import javax.swing.JFileChooser;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.gui.OptionsDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Console;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.MathEngine;
import com.jinteractive.math.Vector2D;

public class TextDisplay extends InputDisplay implements KeyListener {
	public boolean processColor = false;
	private Runnable colorProcess;
	private Thread colorThread;
	private LanguageDefinition langDef = LanguageDefinition.getLanguage("java");

	public TextDisplay(GraphicsPanel panel, Camera camera, Vector2D position, int columns, int minimumLines) {
		super(panel, camera, position, columns, minimumLines);

	}

	public TextDisplay(GraphicsPanel panel, Camera camera, String title, Vector2D position, int minimumColumns,
			int minimumLines) {
		super(panel, camera, title, position, minimumColumns, minimumLines);

	}

	public TextDisplay(GraphicsPanel panel, Camera camera, File file, String title, Vector2D position, int columns,
			int minimumLines) {
		this(panel, camera, title, position, columns, minimumLines);
		openTextFile(file);
	}

	public static String readFileAsString(String fileName) throws Exception {
		String data = "";

		data = new String(Files.readAllBytes(Paths.get(fileName)));

		return data;
	}

	public void openTextFile(File textFile) {
		this.textFile = textFile;
		try {
			setText(readFileAsString(textFile.getAbsolutePath()));
		} catch (Exception e) {
			e.printStackTrace();
			textFile = null;
			destroy();
			return;
		}
		processColor();

	}

	public void keyPressed(KeyEvent e) {
		super.keyPressed(e);
		int down = KeyEvent.CTRL_DOWN_MASK | KeyEvent.SHIFT_DOWN_MASK;
		resetColorTimer();
		if (getFocused() == this && visible) {

			if ((e.getKeyCode() == KeyEvent.VK_S) && ((e.getModifiersEx() & down) == down)) {

			} else if ((e.getKeyCode() == KeyEvent.VK_S) && ((e.getModifiers() & KeyEvent.CTRL_MASK) != 0)) {
				save();

			}
		}
		timer = 0;

	}

	@Override
	public void setText(String text) {
		if (text.trim().equals(getText().trim()) == false) {
			processColor = true;
		}
		super.setText(text);

	}

	public void think(Float delta) {
		super.think(delta);
		if (timer >= 0) {
			timer += delta;
		}
		if (onScreen()) {
			colorTimer += delta;
			if (processColor || colorTimer > 1f) {

				// processColor();
				processColor = false;
				colorTimer = 0;
			}
		}
		if (timer > .15f && timer > 0) {
			timer = -1;
			processColor = false;
			processColor();
		}

	}

	private boolean processingColor;

	public void processColor() {
		if (getLangDef() != null) {
			TextDisplay me = this;
			new Thread(() -> {
				if (processingColor)
					return;
				processingColor = true;
				int[][] cTable = clearColorTable(new int[getColumns()][getLines()]);
				getLangDef().update(me, getText(), cTable);
				getLangDef().update(me, getText(), cTable);
				colorTable = cTable;
				processingColor = false;
			}).start();
		}
	}

	@Override
	public void setChanged(boolean changed) {
		super.setChanged(changed);

		processColor = true;
		colorTimer = 1;

	}

	public void setTables(int columns, int lines) {
		super.setTables(columns, lines);
		setChanged(true);
//		if (processColor || colorTimer > 1f) {
//			processColor();
//			processColor = false;
//			colorTimer = 0;
//		}
		// processColor();
	}

	public int[][] cloneTable(int[][] target) {
		int[][] result = new int[target.length][target[0].length];
		for (int i = 0; i < target.length; i++) {
			for (int j = 0; j < target[0].length; j++) {
				result[i][j] = target[i][j] + 0;
			}
		}
		return result;
	}

	volatile float timer = .99f;

	public void draw(Graphics2D g2d) {

		if (getFocused() == this) {
			// processColor();
		}

		super.draw(g2d);
//		if (processColor) {
//			processColor();
//			processColor = false;
//		} 
	}

	public String selectedToken = "";

	public void setCursor(int newCursor) {
		this.cursor = clamp(0, newCursor, getText().length());
	}

	float colorTimer = 0;

	private void resetColorTimer() {
		colorTimer = 0;
	}

	public static void writeToFile(File file, String text) {
		try {
			FileWriter myWriter = new FileWriter(file.getAbsoluteFile());
			myWriter.write(text);
			myWriter.close();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	public void save() {
		if (textFile != null) {
			writeToFile(textFile, getText().replace("	", "\t"));
		}
	}

	public void keyReleased(KeyEvent arg0) {
		processColor = true;
		// if (getFocused() == this) {
		// processColor();
		// }

	}

	public void keyTyped(KeyEvent e) {

	}

//	public void handleTypeQueue() {
//		// needed for sequential typing
//
//		while (typeQueue.size() > 0) {
//			char c = typeQueue.get(0);
//			if (c == '\n') {
//				int whitespace = getLeadingWhitespace(getLine(getCursorPosition(cursor)[1]));
//				if (getLine(getCursorPosition(cursor)[1]).trim().length() > 0) {
//					for (int i = 0; i < whitespace; i++) {
//						type(' ');
//					}
//				} else {
//					// if the line is only whitespace
//					for (int i = 0; i < whitespace - 1; i++) {
//						type(' ');
//					}
//				}
//
//			}
//			removeHighlighted();
//
//			setText(getText().substring(0, cursor) + c + getText().substring(cursor));
//			setCursor(cursor + 1);
//			getFuture().clear();
//			typeQueue.remove(0);
//		}
//	}
	public static boolean isNumeric(String strNum) {
		if (strNum == null) {
			return false;
		}
		try {
			double d = Double.parseDouble(strNum);
		} catch (NumberFormatException nfe) {
			try {
				int d = Integer.decode(strNum);
			} catch (Exception nfe2) {
				return false;
			}
		}
		return true;
	}

	private class Token {
		public String token;
		public int index;

		public Token(String token, int index) {
			this.token = token;
			this.index = index;
		}
	}

	private ArrayList<Token> tokenList = new ArrayList<Token>();

	public void colorTermGroup(String text, int[][] colorTable, HashMap<String, Integer> map) {
		try {
			//
			MathEngine script = new MathEngine();
			int startIndex = 0;
			int endIndex = text.length();

			for (int i = startIndex; i < Math.min(endIndex, text.length()); i++) {
				String token = script.getNextToken(text, i);

				String trimmed = token.trim();
				if (map.containsKey(trimmed)) {
					if (cursor > i && cursor < i + trimmed.length()) {
						selectedToken = "";
					}
					int colorInt = map.get(trimmed);
					for (int cur = 0; cur < trimmed.length(); cur++) {
						int[] cPos = getCursorPosition(i + cur);
						int col = cPos[0];
						int line = cPos[1];
						if (col >= 0 && col < colorTable.length && line >= 0 && line < colorTable[0].length) {
							colorTable[col][line] = colorInt;
						}

					}

				} else if (isNumeric(token) && map.containsKey("0")) {
					if (cursor > i && cursor < i + trimmed.length()) {
						selectedToken = "";
					}
					int colorInt = map.get("0");
					for (int cur = 0; cur < trimmed.length(); cur++) {
						int[] cPos = getCursorPosition(i + cur);
						int col = cPos[0];
						int line = cPos[1];
						if (col >= 0 && col < colorTable.length && line >= 0 && line < colorTable[0].length) {
							colorTable[col][line] = colorInt;
						}

					}
				} else if (cursor >= i && cursor < i + trimmed.length()) {
					int colorInt = 0x00d511;
					selectedToken = trimmed;
					for (int cur = 0; cur < trimmed.length(); cur++) {
						int[] cPos = getCursorPosition(i + cur);
						int col = cPos[0];
						int line = cPos[1];
						if (col >= 0 && col < colorTable.length && line >= 0 && line < colorTable[0].length) {
							colorTable[col][line] = colorInt;
						}

					}
				} else {
					if (cursor > i && cursor < i + trimmed.length()) {

					}
					if (trimmed.equals(selectedToken)) {
						int colorInt = 0x00d511;
						for (int cur = 0; cur < trimmed.length(); cur++) {
							int[] cPos = getCursorPosition(i + cur);
							int col = cPos[0];
							int line = cPos[1];
							if (col >= 0 && col < colorTable.length && line >= 0 && line < colorTable[0].length) {
								colorTable[col][line] = colorInt;
							}

						}
					}
				}

				i += token.length() - 1;

			}
		} catch (Exception e) {

		}

	}

	@Override
	public void mouseUp(Vector2D mouse, ButtonType button) {
		super.mouseUp(mouse, button);
		timer = 1;
		selectedToken = "";

		// processColor();
	}

	public void colorBetween(String text, int[][] colorTable, String start, String end, String escape, int colorInt) {
		colorBetween(text, colorTable, start, end, escape, colorInt, true);// inclusive
	}

	public void colorBetween(String text, int[][] colorTable, String start, String end, String escape, int colorInt,
			boolean inclusive) {
		colorBetween(text, colorTable, start, end, escape, colorInt, inclusive, false);
	}

	public void colorBetween(String text, int[][] colorTable, String start, String end, String escape, int colorInt,
			boolean inclusive, boolean breakOnNewLine) {
		try {
			MathEngine script = new MathEngine();
			String lastToken = "";
			String part = "";
			int startIndex = 0;
			boolean started = false;
			int beginIndex = 0;
			int endIndex = text.length();
			for (int i = beginIndex; i < endIndex; i++) {
				String token = script.getNextToken(text, i);
				if (token.equals("\n") && breakOnNewLine) {
					break;
				}
				String trimmed = token;
				boolean skip = false;
				if (!lastToken.equals(escape)) {
					if (trimmed.equals(end)) {
						if (started) {
							started = false;
							part += token;

							for (int cur = 0; cur < part.length(); cur++) {
								int[] cPos = getCursorPosition(startIndex + cur);
								int col = cPos[0];
								int line = cPos[1];

								if (col >= 0 && col < columns() && line >= 0 && line < lines()) {
									char ch = getText().charAt(startIndex + cur);
									if ((!inclusive && !start.contains(ch + "") && !end.contains(ch + ""))
											|| inclusive) {
										try {
											colorTable[col][line] = colorInt;
										} catch (Exception e) {

										}
									}
								}
								skip = true;
							}
							part = "";

						}
					}
					if (trimmed.equals(start) && !skip && !started) {
						started = true;
						startIndex = i;
					}

				}
				if (started) {
					part += token;
				}
				lastToken = trimmed;
				i += token.length() - 1;

			}
		} catch (Exception e) {
		}
	}

	public void destroy() {
		super.destroy();
		graphicsPanel.removeKeyListener(this);
	}

	public LanguageDefinition getLangDef() {
		return langDef;
	}

	public void setLangDef(LanguageDefinition langDef) {
		this.langDef = langDef;
	}

}
