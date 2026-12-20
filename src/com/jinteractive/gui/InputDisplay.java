package com.jinteractive.gui;

import java.awt.Color;
import java.awt.Cursor;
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
import com.jinteractive.main.Colors;
import com.jinteractive.main.Console;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.neo.NeoTheme;

public class InputDisplay extends MonoDisplay implements KeyListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;
	public int cursor, ghost_cursor;
	public float cursorTime = 1, time, timeSinceLastSnapshot;
	public boolean showCursor = true;
	public int highlightStart, highlightEnd;
	private boolean isHighlighting;
	public int minimumLines = 1, minimumColumns;
	private Stack<Record> history = new Stack<Record>();
	private Stack<Record> future = new Stack<Record>();
	protected boolean takeFocus;

	public boolean editable = true;
	public boolean selectable = true;
	public File textFile;
	public Callback newLineCallback, tabCallback;

	class Record {
		public String snapshot;
		public int cursor;
		public long time;
		int highlightStart;
		int highlightEnd;

		public Record(String snapshot, int cursor, int highlightStart, int highlightEnd) {
			time = System.currentTimeMillis();
			this.snapshot = snapshot;
			this.cursor = cursor;
			this.highlightStart = highlightStart;
			this.highlightEnd = highlightEnd;

		}
	}

	// settings
	public boolean dynamic = true;

	public InputDisplay(GraphicsPanel panel, Camera camera, int columns, int minimumLines) {
		this(panel, camera, new Vector2D(), columns, minimumLines);
	}

	public InputDisplay(GraphicsPanel panel, Camera camera, Vector2D position, int columns, int minimumLines) {
		super(panel, camera, position, columns, minimumLines);
		this.minimumLines = minimumLines;
		this.minimumColumns = columns;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		dynamic = false;
		if (borderColor == null) {
			borderColor = defaultColor;
		}
		movable = false;
		hoverCursor = textCursor;
		setBorder(new Border(this));

	}

	public final static Color defaultColor = NeoTheme.BORDER;

	public InputDisplay(GraphicsPanel panel, Camera camera, String title, Vector2D position, int minimumColumns,
			int minimumLines) {
		super(panel, camera, position, minimumColumns, minimumLines);
		this.title = title;
		this.minimumLines = minimumLines;
		this.minimumColumns = minimumColumns;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		dynamic = false;
		if (borderColor == null) {
			borderColor = defaultColor;
		}
		movable = false;
		hoverCursor = textCursor;
		setBorder(new Border(this));

	}

	public InputDisplay(Display parent, String title, int columns, int lines) {
		this(parent.graphicsPanel, parent.getCamera(), title, new Vector2D(), columns, lines);
		setBorder(new Border(this));

	}

	public void highlightRow(int row) {
		for (int i = 0; i < columns(); i++) {
			invert(i, row, true);
		}
	}

	public void highlightRow(int row, int color) {
		highlightRow(row);
		colorRow(row, color);
	}

	public void setValue(Object value) {
		setText(value.toString());

	}

	public Object getValue() {
		return getText();
	}

	private boolean initialTick = false;
	private static Cursor textCursor = new Cursor(Cursor.TEXT_CURSOR);
	public Color borderColor = defaultColor;
	public boolean highlightOnFocus = true;

	public void think(Float delta) {
		if (onScreen() || initialTick == false) {
			Vector2D mousePosition = getCamera().getWorldMouse();
			boolean inBounds = isHovered();
			super.think(delta);
			handleTypeQueue();

			printText();
			topPadding = 7;
			if (isHighlighting) {
				int[] mouseCell = inCell(getCamera().getWorldMouse());
				int col = mouseCell[0];
				int line = mouseCell[1];
				int index = getLineStartIndex(line)
						+ Math.min(col, getLineLength(line) + (getLineEnd(line) == '\n' ? -1 : 0));
				highlightEnd = clamp(0, index, Math.max(0, getText().length()));
				;
			}
			clearInvertTable();

			if (highlightEnd > highlightStart) {

				for (int i = clamp(0, highlightStart, getText().length() - 1); i <= highlightEnd; i++) {
					int[] cpos = getCursorPosition(i);
					int c = cpos[0];
					int l = cpos[1];
					if (c >= 0 && l >= 0 && c < columns() && l < lines()) {
						invertTable[c][l] = true;
					}
				}
			} else if (highlightEnd < highlightStart) {
				for (int i = highlightEnd; i <= clamp(0, highlightStart, getText().length() - 1); i++) {
					int[] cpos = getCursorPosition(i);
					int c = cpos[0];
					int l = cpos[1];

					if (c >= 0 && l >= 0 && c < columns() && l < lines()) {
						invertTable[c][l] = true;
					}
				}
			} else {

				if ((getFocused() == this) && editable) {

					time += delta;
					if (time < cursorTime / 2) {

						int[] cPos = getCursorPosition(cursor);
						if (cPos[0] != -1) {
							invert(cPos[0], cPos[1], showCursor);
						}

					}
					if (time > cursorTime) {
						time = 0;
						showCursor = true;
					}

				} else {
					time = 0;
				}
			}

			if (dynamic) {
				if (lines() != Math.max(minimumLines, getTextLines())
						|| columns() != Math.max(minimumColumns, getLongestLineLength())) {
					setTables(Math.max(minimumColumns, getLongestLineLength()), Math.max(minimumLines, getTextLines()));
				}
			}

			if (!isChanged()) {

			}

		}
		initialTick = true;
	}

	public void setTables(int columns, int lines) {
		super.setTables(columns, lines);
		setChanged(true);
	}

	@Override
	public void setTables() {

		super.setTables();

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

	@Override
	public void draw(Graphics2D g2d) {

		if (!isEnabled()) {
			isHighlighting = false;
			highlightStart = highlightEnd = cursor;
		}
		super.draw(g2d);
	}

	public void setCursor(int newCursor) {
		this.cursor = clamp(0, newCursor, getText().length());
	}

	private HashMap<String, int[]> cursorCache = new HashMap<String, int[]>();

	public int[] getCursorPosition(int cursor) {
		if (cursor == 0) {
			return new int[] { 0, 0 };
		}
//		if (cursorCache.get(cursor + "") != null) {
//			int[] data = cursorCache.get(cursor + "");
//
//			return data;
		// }
		String text = "";
		try {
			text = getText().substring(0, cursor);
		} catch (Exception e) {
			text = getText();
		}
		String[] split = { text };
		if (text.contains("\n")) {
			split = text.split("\n");
		}
		int lines = split.length - 1;

		if (text.endsWith("\n")) {

			// lines += 1;
			int count = 0;
			for (int i = 0; i < text.length(); i++) {
				char c = text.charAt(text.length() - 1 - i);
				if (c == '\n') {
					count++;
				} else {
					break;
				}
			}
			lines += count;
			if (text.trim().length() == 0) {
				lines++;
			}
		}

		if (split.length == 0) {
			return new int[] { 0, lines };
		}
		int cs = split[split.length - 1].length();
		int ls = lines;

		if (text.endsWith("\n")) {
			cs = 0;

		}

		return new int[] { cs, ls };

//		if (cursor == 0)
//			return new int[] { 0, 0 };
//		if (cursorCache.get(cursor + "") != null) {
//			int[] data = cursorCache.get(cursor + "");
//			cursorCache.remove(cursor + "");
//			return data;
//		}
//		for (int j = 0; j < lines(); j++) {
//			for (int i = 0; i < columns(); i++) {
//				if (indexTable[i][j] == cursor) {
//					int[] p = new int[] { i, j };
//					cursorCache.put(cursor + "", p);
//					return p;
//				}
//
//			}
//		}

		// return new int[] { -1, -1 };
	}
	/*
	 * try { String split[] = getText().split("\n"); int offset = 0; int lineBoost =
	 * 0; for (int i = 0; i < split.length; i++) { String line = split[i]; int
	 * length = line.length(); if (offset + length < cursor) { lineBoost++; offset
	 * += length + 1; } else { break; } }
	 * 
	 * for (int j = lineBoost; j < lines(); j++) { for (int i = 0; i < columns();
	 * i++) {
	 * 
	 * int index = indexTable[i][j]; if (index == cursor) { int[] p = new int[] { i,
	 * j }; cursorCache.put(cursor+"", p); return p; }
	 * 
	 * // System.out.println("asdasdasd"); if (index == getText().length() - 1) {
	 * 
	 * // cursor must be at the end of the line if (charTableBuffer[i][j] == '\n') {
	 * int[] p = new int[] { 0, Math.min(j + 1, lines() - 1) };
	 * cursorCache.put(cursor+"", p); return p;
	 * 
	 * } else {
	 * 
	 * int ni = (i + 1) % columns(); if (ni != 0) { int[] p = new int[] { ni, j };
	 * cursorCache.put(cursor+"", p); return p; } else { int[] p = new int[] { ni,
	 * Math.min(j + 1, lines() - 1) };; cursorCache.put(cursor+"", p); return p;
	 * 
	 * } } } } } // System.out.println("asdasdasd"); } catch (Exception e) {
	 * e.printStackTrace(); return getCursorPosition(cursor); // TODO possible
	 * infinte loop :P }
	 * 
	 * return getCursorPosition(this.cursor); // TODO possible infinte loop :P }
	 */

	public boolean arrowKeysEnabled = true;

	public void keyPressed(KeyEvent e) {
		if (getFocused() == this && visible) {
			char c = e.getKeyChar();
			int key = e.getKeyCode();

			if (c == '\n') {
				newLine();
			}
			if (key == KeyEvent.VK_ESCAPE) {
				if (Display.getFocused() == this) {
					Display.setFocused(null);
				}
			}
			boolean controlButton = e.isControlDown();
			if (Settings.isMac()) {
				controlButton = e.isMetaDown();
			}
			if (!controlButton) {
				int originalCursor = cursor;

				if (key == KeyEvent.VK_LEFT && editable && arrowKeysEnabled) {
					setCursor(cursor - 1);
				} else if (key == KeyEvent.VK_RIGHT && editable && arrowKeysEnabled) {
					setCursor(cursor + 1);
				} else if (key == KeyEvent.VK_UP && editable && arrowKeysEnabled) {
					int[] cPos = getCursorPosition(cursor);
					int col = cPos[0];
					int line = cPos[1];
					if (line > 0) {
						setCursor(getLineStartIndex(line - 1) + Math.min(col, getLineLength(line - 1) - 1));
					}
				} else if (key == KeyEvent.VK_DOWN && editable && arrowKeysEnabled) {
					int[] cPos = getCursorPosition(cursor);
					int col = cPos[0];
					int line = cPos[1];
					if (line < lines() - 1) {
						setCursor(getLineStartIndex(line + 1)
								+ (getLineLength(line + 1) < col ? getLineLength(line + 1) - 1 : col));
					}
				}
				if (originalCursor != cursor) {
					if (e.isShiftDown()) {
						highlightEnd = cursor;
						// highlightDown = true;
					} else {
						highlightEnd = highlightStart = cursor;
						// highlightDown = false;
					}
				}

			}

			if (key == KeyEvent.VK_BACK_SPACE && editable) {
				backspace();
			} else if (key == KeyEvent.VK_DELETE && editable) {
				if (highlightEnd == highlightStart) {
					if (getText().length() > 0 & cursor < getText().length()) {

						setCursor(cursor);

						setText(getText().substring(0, cursor) + getText().substring(cursor + 1));
					}
				} else {
					removeHighlighted();
				}
			} else if (key == KeyEvent.VK_TAB && editable) {
				createHistoricRecord();
				int down = KeyEvent.SHIFT_DOWN_MASK;
				if (tabCallback == null) {
					if (getHighlighted().length() > 0 && getHighlighted().contains("\n")) {
						String highlighted = getHighlighted();
						int old = getText().length();
						int st = highlightStart;
						int en = highlightEnd;
						String replacement = highlighted.replaceAll("(?m)^", "\t");
						if ((e.getModifiersEx() & down) == down) {
							replacement = highlighted.replaceAll("(?m)^    ", "");
						}

						removeHighlighted();

						setText(getText().substring(0, cursor) + replacement + getText().substring(cursor));
						highlightStart = st;
						if ((e.getModifiersEx() & down) == down) {
							highlightEnd = en - Math.abs(getText().length() - old);
						} else {
							highlightEnd = en + Math.abs(getText().length() - old);
						}
					} else {
						for (int i = 0; i < 4; i++) {
							type(' ');
						}
					}
				} else {
					tabCallback.action();
				}

			} else if (legalCharacters.contains(c + "") && getFocused() == this && editable && visible
					&& controlButton == false) {

				if (getLineLength(lines() - 1) + 1 >= columns() && !dynamic) {
					onOverflow(c);
					return;
				}
				if (c == '\n' && getCursorPosition(cursor)[1] + 1 >= lines() && !dynamic) {

					return;
				}
				if (c == '\n' || c == ' ') {
					createHistoricRecord();
				}

				removeHighlighted();
				type(c);
				time = 0;
				showCursor = true;
			}

			else if ((e.getKeyCode() == KeyEvent.VK_V) && controlButton) {
				paste();
			}

			else if ((e.getKeyCode() == KeyEvent.VK_Y && (e.getModifiers() & KeyEvent.CTRL_MASK) != 0)
					|| (e.getKeyCode() == KeyEvent.VK_Z && (e.getModifiers() & KeyEvent.CTRL_MASK) != 0
							&& (e.getModifiers() & KeyEvent.SHIFT_MASK) != 0)) {
				redo();
			} else if ((e.getKeyCode() == KeyEvent.VK_Z) && controlButton) {

				undo();
			} else if ((e.getKeyCode() == KeyEvent.VK_R) && controlButton) {
			}

			else if ((e.getKeyCode() == KeyEvent.VK_S)
					&& ((e.getModifiers() & KeyEvent.CTRL_MASK & KeyEvent.SHIFT_MASK) != 0)) {

			} else if ((e.getKeyCode() == KeyEvent.VK_O) && controlButton) {

			} else if ((e.getKeyCode() == KeyEvent.VK_S) && controlButton) {

			} else if ((e.getKeyCode() == KeyEvent.VK_A) && controlButton && selectable) {
				selectAll();

			} else if (highlightStart != highlightEnd && selectable) {
				if ((e.getKeyCode() == KeyEvent.VK_C) && controlButton) {
					copy();
				}

				if ((e.getKeyCode() == KeyEvent.VK_X) && controlButton) {
					cut();
				}
			}

			time = 0;
			showCursor = true;
		}
		if (getFocused() == this) {
			int[] cursorPosition = getCursorPosition(cursor);
			Vector2D worldPosition = new Vector2D(
					cursorPosition[0] * MonoDisplay.getFullCellWidth() + MonoDisplay.getFullCellWidth() / 2,
					cursorPosition[1] * MonoDisplay.getFullCellHeight() + MonoDisplay.getFullCellHeight() / 2);
		}
	}

	/*
	 * called when a non dynamic InputDisplay tries to add a new character when it
	 * is full originally for adding a new page automatically when the text area is
	 * full
	 */
	public void onOverflow(char c) {
	}

	public void backspace() {
		if (highlightEnd == highlightStart) {
			if (cursor > 0) {
				int[] cpos = getCursorPosition(cursor);
				if (cpos[0] >= 4) {
					if (getText().substring(cursor - 4, cursor).equals("    ") && cpos[0] % 4 == 0) {
						createHistoricRecord();
						for (int del = 0; del < 4; del++) {
							setText(getText().substring(0, cursor - 1) + getText().substring(cursor));
							setCursor(cursor - 1);
						}
					} else {
						setText(getText().substring(0, cursor - 1) + getText().substring(cursor));
						setCursor(cursor - 1);
					}
				} else {
					setText(getText().substring(0, cursor - 1) + getText().substring(cursor));
					setCursor(cursor - 1);
				}

			}
		} else {
			removeHighlighted();
		}

	}

	public void selectAll() {
		highlightStart = 0;
		highlightEnd = Math.max(0, getText().length() - 1);
	}

	public void newLine() {
		if (newLineCallback != null) {
			newLineCallback.action();
		}
	}

	public static void writeToFile(File file, String text) {
		try {
			FileWriter myWriter = new FileWriter(file.getAbsoluteFile());
			myWriter.write(text);
			myWriter.close();
			// System.out.println("Successfully wrote to " + file.getName());
		} catch (IOException e) {
			System.out.println("An error occurred writing to " + file.getName());
			e.printStackTrace();
		}
	}

	public void keyReleased(KeyEvent e) {
		if (getFocused() == this && visible) {
			char c = e.getKeyChar();
			int key = e.getKeyCode();

			if (e.isShiftDown()) {
				resetHighlight();
			}
		}
	}

	public void keyTyped(KeyEvent e) {

	}

	protected ArrayList<Character> typeQueue = new ArrayList<Character>();
	public boolean autoWrap;

	public void type(char c) {
		removeHighlighted();
		typeQueue.add(c);
	}

	@Override
	public void setText(String text) {
		if (this instanceof MenuButtonDisplay && text.equals(getText())==false) {
			try {
				throw new Exception("omni:" + text);
			} catch (Exception e) {
			//	e.printStackTrace();
			}
		}
		if (text == null) {
			text = "";
		}
		if (getText().equals(text) == false) {
			cursorCache.clear();
		}
		if (autoWrap) {
			super.setText(InputDisplay.wrap(text.toString(), minimumColumns - 3));
		} else {
			super.setText(text);
		}
	}

	public int getLeadingWhitespace(String line) {
		int count = 0;
		for (char c : line.toCharArray()) {
			if (Character.isWhitespace(c)) {
				count++;
			} else {
				break;
			}
		}
		return count;
	}

	public void handleTypeQueue() {
		// needed for sequential typing

		while (typeQueue.size() > 0) {
			char c = typeQueue.get(0);
			if (!legalCharacters.contains(c + "")) {
				typeQueue.remove(0);
				continue;
			}
			if (c == '\n') {
				int whitespace = getLeadingWhitespace(getLine(getCursorPosition(cursor)[1]));
				if (getLine(getCursorPosition(cursor)[1]).trim().length() > 0) {
					for (int i = 0; i < whitespace; i++) {
						type(' ');
					}
				} else {
					// if the line is only whitespace
					for (int i = 0; i < whitespace - 1; i++) {
						type(' ');
					}
				}

			}
			removeHighlighted();
			int l1 = getText().length();
			setText(getText().substring(0, cursor) + c + getText().substring(cursor));
			if (System.currentTimeMillis() - timeSinceLastSnapshot > 5000) {
				createHistoricRecord();
			}

			if (dynamic) {

			}
			if (autoWrap) {
				setText(wrap(getText(), columns() - 3));
			}
			setCursor(cursor + getText().length() - l1);
			getFuture().clear();
			typeQueue.remove(0);
			cursorCache.clear();
		}
	}

	public void append(String add) {
		setText(getText() + add);
	}

	public void prepend(String add) {
		setText(add + getText());
	}

	public void resetHighlight() {
		highlightEnd = highlightStart = 0;
		isHighlighting = false;
	}

	public void removeHighlighted() {
		if (highlightEnd != highlightStart) {
			int hs = 0;
			int he = 0;
			if (highlightStart < highlightEnd) {
				hs = clamp(0, highlightStart, getText().length() - 1);
				he = clamp(0, highlightEnd + 1, getText().length());

			} else {
				hs = clamp(0, highlightEnd, getText().length() - 1);
				he = clamp(0, highlightStart + 1, getText().length());
			}
			createHistoricRecord();
			try {
				setText(getText().substring(0, hs) + getText().substring(he));
			} catch (Exception e) {
			}
			cursor = hs;
			resetHighlight();

		}
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {

		if (!isEnabled())
			return;
		int[] mouseCell = inCell(getCamera().getWorldMouse());

		int col = mouseCell[0];
		int line = mouseCell[1];
		int index = getLineStartIndex(line) + Math.min(col, getLineLength(line) + (getLineEnd(line) == '\n' ? -1 : 0));

		if (isHovered()) {

			switch (button) {
			case LEFT:

				if (selectable) {
					cursor = highlightEnd = highlightStart = clamp(0, index, Math.max(0, getText().length()));
					isHighlighting = true;
				}
				break;
			case MIDDLE:
				break;
			case RIGHT:
				break;
			}
		}

//		if (getFocused() == this)
//			Console.log(this + ":d" + Arrays.toString(mouseCell));
	}

	public void onClick(int col, int line) {

	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {

		int[] mouseCell = inCell(getCamera().getWorldMouse());

		int col = mouseCell[0];
		int line = mouseCell[1];
		int index = getLineStartIndex(line) + Math.min(col, getLineLength(line) + (getLineEnd(line) == '\n' ? -1 : 0));
		// int index = getLineStartIndex(line) + Math.min(col, getLineLength(line) +
		// (getLineEnd(line) == '\n' ? -1 : 0));
		if (selectable && isHighlighting) {

			switch (button) {
			case LEFT:
				if (selectable) {
					cursor = highlightEnd = clamp(0, index, Math.max(0, getText().length()));
					isHighlighting = false;
				}

				if (Display.getFocused() == this) {
					// onClick(col, line);
				}

				break;
			case MIDDLE:
				break;
			case RIGHT:

				break;
			}
		}
//		if (getFocused() == this)
//			Console.log(this + ":u" + Arrays.toString(mouseCell));
	}

	public String getHighlighted() {

		if (highlightStart == highlightEnd) {
			return "";
		}
		String highlighted = "";
		if (highlightStart < highlightEnd) {
			highlighted = getText().substring(highlightStart, Math.min(getText().length(), highlightEnd + 1));
		} else {
			highlighted = getText().substring(highlightEnd, Math.min(getText().length(), highlightStart + 1));
		}
		return highlighted;
	}

	public void copy() {

		StringSelection selection = new StringSelection(getHighlighted());
		// Console.log(getHighlighted());
		Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
		clipboard.setContents(selection, selection);
	}

	public void paste() {

		if (!editable) {
			return;
		}
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			String data = (String) clipboard.getData(DataFlavor.stringFlavor).toString();
			insertText(data);
		} catch (UnsupportedFlavorException e1) {
			e1.printStackTrace();
		} catch (IOException e1) {
			e1.printStackTrace();
		}
	}

	public void insertText(String text) {
		insert(text, highlightStart == highlightEnd ? cursor : highlightStart);
	}

	public void insert(String text, int index) {
		int cursor = index;
		createHistoricRecord();
		removeHighlighted();
		int l1 = getText().length();

		setText(getText().substring(0, cursor) + text + getText().substring(cursor));
		if (autoWrap) {
			setText(InputDisplay.wrap(getText().toString(), minimumColumns - 3));
		}
		setCursor(this.cursor + (getText().length() - l1));
		// this.cursor += text.length();
	}

	public void cut() {
		createHistoricRecord();

		copy();
		if (!editable) {
			return;
		}
		removeHighlighted();
	}

	public void undo() {
		if (history.size() > 0 && editable) {
			Record record = history.pop();
			getFuture().push(createHistoricRecord(false));
			setText(record.snapshot);
			cursor = record.cursor;
			highlightStart = record.highlightStart;
			highlightEnd = record.highlightEnd;
		}
	}

	public void redo() {
		if (getFuture().size() > 0 && editable) {

			Record record = getFuture().pop();
			setText(record.snapshot);
			cursor = record.cursor;

			history.push(record);
		}
	}

	public Record createHistoricRecord() {
		return createHistoricRecord(true);
	}

	public Record createHistoricRecord(boolean push) {
		// TODO check for duplicates
		Record record = new Record(getText() + "", cursor, highlightStart, highlightEnd);
		if (push) {
			history.push(record);
			timeSinceLastSnapshot = System.currentTimeMillis();
			if (history.size() > 100) {
				// TODO remove oldest record

			}
		}
		return record;
	}

	public void rightClickMenuRequest() {
		super.rightClickMenuRequest();
		InputDisplay self = this;
		if (shortcuts == null) {
			shortcuts = new OptionsDisplay(graphicsPanel, getCamera(), new Vector2D(), "",
					new String[] { "cut", "copy", "paste" }) {
				public void onSelect(int selectedRow, String line) {
					visible = false;
					line = line.trim();

					if (line.equals("cut")) {
						self.cut();
					} else if (line.equals("copy")) {
						self.copy();
					} else if (line.equals("paste")) {
						self.paste();

					} else if (line.equals("delete display")) {
						Console.log(1, "deleting");
						self.destroy();
					}

				}

				@Override
				public void onMouseUp(Vector2D mouse, ButtonType button) {
					super.onMouseUp(mouse, button);
					if (button == ButtonType.LEFT) {
						visible = false;
					}
				}
			};
			shortcuts.visible = false;
			shortcuts.getBorder("outline").backgroundColor = Color.black;
		}
		if (shortcuts != null) {
			graphicsPanel.switchRightClickMenu(shortcuts);
		}
	}

	public void destroy() {
		super.destroy();
		graphicsPanel.removeKeyListener(this);
	}

	public Stack<Record> getFuture() {
		return future;
	}

	public void setFuture(Stack<Record> future) {
		this.future = future;
	}

}
