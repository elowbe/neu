package com.jinteractive.gui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.util.HashMap;
import java.util.*;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public abstract class MonoDisplay extends Display {
	public String legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .:;',?![] {}\\|/><+=_-!@#~`$%^&*()\"\n  ";
	public char[][] charTable, charTableBuffer;
	public int[][] colorTable;
	public int[][] tempColorTable;
	private int[][] colorTableBuffer;
	boolean[][] invertTable, invertTableBuffer;
	int[][] indexTable;
	private String text = "";
	public String title;
	private int totalTextLines;
	public Color borderColor = Color.white, cellBackgroundColor = Color.gray;
	static AlphaComposite defaultComposite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER);
	static AlphaComposite invertComposite = AlphaComposite.getInstance(AlphaComposite.CLEAR);
	private volatile int columns, lines;
	public float letterSpacing = -1;
	public float lineSpacing = -1;
	public boolean showMouseCursor = true;
	private boolean changed = false;
	public boolean overrideLetterSpacing = false;
	public boolean overrideLineSpacing = false;

	public boolean isChanged() {
		return changed;
	}

	public void setChanged(boolean changed) {
		this.changed = changed;

	}

	public MonoDisplay(GraphicsPanel panel, Camera camera, Vector2D position, int columns, int lines) {
		super(panel, camera, new Box(position, new Vector2D()));
		bounds.size.x = columns * getCellWidth();
		bounds.size.y = lines * getCellHeight();
		setTables(columns, lines);
		font = null;
	}

	private boolean refresh;

	public void setTables() {
		setTables(columns, lines);
	}

	public void setTables(int columns, int lines) {
		if (this.getColumns() == columns && this.getLines() == lines) {
			return;
		}
		lastW = this.columns;
		lastH = this.lines;
		this.setColumns(columns);
		this.setLines(lines);

		if (charTable != null) {
			char[][] newCharTable = new char[columns][lines];
			for (int i = 0; i < Math.min(columns, charTable.length); i++) {
				for (int j = 0; j < Math.min(lines, charTable[0].length); j++) {
					newCharTable[i][j] = charTable[i][j];
				}
			}

			charTable = newCharTable;
			charTableBuffer = charTable.clone();
		} else {
			charTable = new char[columns][lines];
			charTableBuffer = new char[columns][lines];
		}

		if (colorTable != null) {
			int[][] newcolorTable = new int[columns][lines];
			int[][] newcolorTable2 = new int[columns][lines];

			for (int i = 0; i < Math.min(columns, colorTable.length); i++) {
				for (int j = 0; j < Math.min(lines, colorTable[0].length); j++) {
					newcolorTable[i][j] = colorTable[i][j];
					newcolorTable2[i][j] = colorTableBuffer[i][j];
				}
			}

			colorTable = newcolorTable;
			colorTableBuffer = newcolorTable2;
		} else {
			colorTable = clearColorTable(new int[columns][lines]);
			colorTableBuffer = clearColorTable(new int[columns][lines]);
		}

		invertTable = new boolean[columns][lines];
		indexTable = new int[columns][lines];
		// colorTable = clearColorTable(new int[columns][lines]);
		tempColorTable = new int[columns][lines];

		invertTableBuffer = new boolean[columns][lines];
		// setColorTableBuffer(new int[columns][lines]);

		bounds = new Box(bounds.position,
				new Vector2D(columns * getCellWidth(), lines * getCellHeight() + getCellHeight() * .75));
		resizeDisplayImage();
		clearIndexTable();

		clearTempColorTable();
		setChanged(true);

	}

	private transient String legalCharactersSource;
	private transient boolean[] legalCharacterTable;

	/**
	 * Membership test for {@link #legalCharacters}, backed by a lookup table. The
	 * String.indexOf scan this replaces ran for every character cell every frame.
	 */
	protected boolean isLegalCharacter(char c) {
		if (legalCharacterTable == null || legalCharactersSource != legalCharacters) {
			boolean[] table = new boolean[128];
			String source = legalCharacters;
			for (int i = 0; i < source.length(); i++) {
				char legal = source.charAt(i);
				if (legal < table.length) {
					table[legal] = true;
				}
			}
			legalCharacterTable = table;
			legalCharactersSource = source;
		}
		if (c < legalCharacterTable.length) {
			return legalCharacterTable[c];
		}
		return legalCharacters.indexOf(c) >= 0;
	}

	public void think(Float delta) {
		charTableBuffer = charTable;
		invertTableBuffer = invertTable;
		setColorTableBuffer(colorTable);
	}

	private float cellWidth = getCellWidth();
	private float cellHeight = getCellHeight();
	public boolean drawAll = false;
	public boolean drawBackground = false;
	private static final BasicStroke resetStoke = new BasicStroke(1);

	public void draw(Graphics2D g2d) {

		// g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
		// RenderingHints.VALUE_ANTIALIAS_OFF);
		// g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
		// RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		if (getCellWidth() != cellWidth || getCellHeight() != cellHeight) {
			bounds.size.x = getColumns() * getCellWidth();
			bounds.size.y = getLines() * getCellHeight();
			cellWidth = getCellWidth();
			cellHeight = getCellHeight();
		}

		if (!onScreen())
			return;
		float cellW = getCellWidth();
		float cellH = getCellHeight();
		int[] mouse = inCell(getCamera().getWorldMouse());
		float padding = 5;
		if (borderColor.getAlpha() > 0) {
			g2d.setColor(borderColor);
			double width = bounds.size.getX();
			double height = bounds.size.getY();
			if (isEnabled()) {
				g2d.setColor( !isFocused() ? Colors.gray : Colors.black);
				g2d.fillRoundRect((int)(-padding), (int)(-padding), (int) (width + padding * 2), (int) (height + padding * 2), 12, 12);

				// Draw border
				Stroke oldStroke = g2d.getStroke();

				g2d.setColor(Colors.gray);

				g2d.setStroke(new BasicStroke(2));
				g2d.drawRoundRect((int)(-padding), (int)(-padding), (int) (width + padding * 2), (int) (height + padding * 2), 12, 12);

				g2d.setStroke(oldStroke);

			}
			// g2d.drawRect(0, 0, (int) bounds.size.getX(), (int) bounds.size.getY());
		}

		try {
			int lastColor = 0;

			// Everything below is invariant across cells; recomputing it per cell (and
			// allocating a Rectangle and half a dozen Vector2D objects each time) was
			// the dominant cost of drawing text.
			final java.awt.Rectangle clipBounds = g2d.getClipBounds();
			final float letterSpacing2 = Settings.getLetterSpacing() * 2;
			final float halfLineSpacing = Settings.getLineSpacing() / 2;
			final Camera cam = getCamera();
			final float viewWidth = graphicsPanel.getWidth() / cam.zoom;
			final float viewHeight = graphicsPanel.getHeight() / cam.zoom;
			// Screen-space origin of cell (0,0), matching bounds.position - camera +
			// getCellDrawPosition(col, line).
			final float originX = bounds.position.x - cam.x + viewWidth / 2;
			final float originY = bounds.position.y - cam.y + viewHeight / 2;

			for (int j = 0; j < charTableBuffer[0].length; j++) {
				for (int i = 0; i < charTableBuffer.length; i++) {
					boolean inverted = invertTableBuffer[i][j] || (showMouseCursor && isEnabled() && mouse[0] == i
							&& mouse[1] == j && bounds.contains(getCamera().getWorldMouse()));
					boolean back = drawBackground;
					float col = i * cellW;

					float line = j * cellH;
					if (charTableBuffer[i][j] == 0 && !inverted && !drawAll) {
						break;
					}

					if (clipBounds != null) {
						if (!clipBounds.contains((int) col + cellW / 8 - letterSpacing2,
								(int) line + cellH - cellH / 3 + halfLineSpacing)) {
							continue;
						}
					}
					float screenX = originX + col;
					float screenY = originY + line;

					if ((screenX + cellW) < 0 || (screenY + cellH) < 0 || screenX > viewWidth || screenY > viewHeight) {

						// g2d.fillRect((int) col, (int) line, cellW, cellH);
						continue;
					} else {
						// Console.log(p);
					}
					int newColor = colorTable[(int) i][(int) j];
					int tempColor = tempColorTable[i][j];
					if (tempColor != 0) {
						newColor = tempColor;
					}

					Color color = Color.white;
					if (newColor != lastColor) {
						color = Colors.hex(newColor);
					}
					if (charTableBuffer[i][j] == 0 && charTable[i][j] == 0 && !drawAll) {
						if (invertTableBuffer[i][j]) {
							g2d.setStroke(resetStoke);
							g2d.setColor(color != null ? color : Color.red);

							g2d.fillRect((int) ((float) col) - 1,
									(int) (line ), (int) (cellW + 1), (int) (cellH + 1));
							g2d.drawRect((int) ((float) col ) - 1,
									(int) (line), (int) (cellW + 1), (int) (cellH + 1));
						}

						continue;
					}

					if (!inverted) {
						if (color != null) {
							g2d.setColor(color != null ? color : Color.white);
						}
						if (back) {
							drawBackground(g2d, i, j);
						}
						if (charTableBuffer[i][j] != 0) {
							drawCharacter(g2d, i, j);
						}

					} else {
						if (inverted && canInvert(i, j)) {
							if (color != null) {
								g2d.setColor(color != null ? color : Color.red);
							}
							g2d.setStroke(resetStoke);
							g2d.fillRect((int) ((float) col + Math.abs(Settings.getLetterSpacing() * 2)) - 1,
									(int) (line ), (int) (cellW + 1), (int) (cellH + 1));
							g2d.drawRect((int) ((float) col + Math.abs(Settings.getLetterSpacing() * 2)) - 1,
									(int) (line), (int) (cellW + 1), (int) (cellH + 1));
						}
						g2d.setColor(Color.black);
						if (back) {
							drawBackground(g2d, i, j);
						}
						if (charTableBuffer[i][j] != 0) {
							drawCharacter(g2d, i, j);
						}
					}
					if (!isLegalCharacter(charTableBuffer[i][j])) {
						// g2d.setColor(Color.red);
						if (back) {
							drawBackground(g2d, i, j);
						}
						if (charTableBuffer[i][j] != 0) {
							drawCharacter(g2d, i, j);
						}
					}
					tempColorTable[i][j] = 0x0;
				}
			}
		} catch (ArrayIndexOutOfBoundsException e) {

		}
		// clearTempColorTable();
		// g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
		// RenderingHints.VALUE_ANTIALIAS_ON);
	}

	public boolean canInvert(int x, int y) {
		return true;
	}

	public Vector2D getCellDrawPosition(float col, float line) {
		return new Vector2D(col, line).sub(new Vector2D(-graphicsPanel.getWidth() / getCamera().zoom / 2,
				-graphicsPanel.getHeight() / getCamera().zoom / 2));
	}

	// Single-character strings for the range that covers virtually all rendered
	// text, so drawing a cell doesn't allocate a String per character per frame.
	private static final String[] CHAR_STRINGS = new String[128];
	static {
		for (int c = 0; c < CHAR_STRINGS.length; c++) {
			CHAR_STRINGS[c] = String.valueOf((char) c);
		}
	}

	protected static String charString(char c) {
		return c < CHAR_STRINGS.length ? CHAR_STRINGS[c] : String.valueOf(c);
	}

	public void drawCharacter(Graphics2D g2d, int i, int j) {

		final float cellW = getCellWidth();
		final float cellH = getCellHeight();
		float col = i * cellW;
		float line = j * cellH;
		java.awt.Rectangle clipBounds = g2d.getClipBounds();
		if (clipBounds != null) {
			if (!clipBounds.contains((int) col + cellW / 8 - Settings.getLetterSpacing() * 2,
					(int) line + cellH - cellH / 3 + Settings.getLineSpacing() / 2)) {
				return;
			}
		}
		if (font != null) {
			g2d.setFont(font);
		}
		g2d.drawString(charString(charTableBuffer[i][j]), (int) col - Settings.getLetterSpacing() * 2,
				(int) line + cellH / 2 + Settings.getLineSpacing() + 4);

		// if (charTableBuffer[i][j] == '\n') {
		// g2d.fillOval((int) col + cellW / 4, (int) line + cellH / 2 - 4, 8, 8);
		// }

	}

	public void drawBackground(Graphics2D g2d, int i, int j) {
//
//		final int cellW = getCellWidth();
//		final int cellH = getCellHeight();
//		float col = i * cellW;
//		float line = j * cellH;
//		if (g2d.getClipBounds() != null) {
//
//			Vector2D p = new Vector2D((int) col + cellW / 8 - Settings.getLetterSpacing() * 2,
//					(int) line + cellH - cellH / 3 + Settings.getLineSpacing() / 2);
//			if (!g2d.getClipBounds().contains(p)) {
//				return;
//			}
//		}
//		g2d.drawString(charTableBuffer[i][j] + "", (int) col + cellW / 8 - Settings.getLetterSpacing() * 2,
//				(int) line + cellH - cellH / 3 + Settings.getLineSpacing() / 2);
//
//		// if (charTableBuffer[i][j] == '\n') {
//		// g2d.fillOval((int) col + cellW / 4, (int) line + cellH / 2 - 4, 8, 8);
//		// }

	}

	public Vector2D getCellWorldPosition(int col, int line) {
		float cellW = getCellWidth();
		float cellH = getCellHeight();

		Vector2D p = bounds.position.add(getCamera().mult(-1)).add(new Vector2D(col, line)).sub(new Vector2D(
				-graphicsPanel.getWidth() / getCamera().zoom / 2, -graphicsPanel.getHeight() / getCamera().zoom / 2));

		return p;
	}

	public boolean isCellOnScreen(int col, int line) {
		float cellW = getCellWidth();
		float cellH = getCellHeight();
		Vector2D p = getCellWorldPosition(col, line);

		if ((p.x + cellW) < 0 || (p.y + cellH) < 0 || p.x > (graphicsPanel.getWidth() / getCamera().zoom)
				|| p.y > (graphicsPanel.getHeight() / getCamera().zoom)) {
			return true;
		}
		return false;
	}

	public static int getFullCellWidth() {
		return (int) ((Settings.cellWidth * (Math.max(1f, Settings.getGuiScale())) + Settings.getLetterSpacing()));
	}

	public static int getFullCellHeight() {
		return (int) (Settings.cellHeight * (Math.max(1f, Settings.getGuiScale())) + Settings.getLineSpacing());
	}

	public float getCellWidth() {
		if (overrideLetterSpacing == false)
			return getFullCellWidth();
		return ((Settings.cellWidth * (Math.max(1f, Settings.getGuiScale())) + letterSpacing));
	}

	public float getCellHeight() {
		if (overrideLineSpacing == false)
			return getFullCellHeight();
		return (Settings.cellHeight * (Math.max(1f, Settings.getGuiScale())) + lineSpacing);
	}

	public int columns() {
		return getColumns();
	}

	public int lines() {
		return getLines();
	}

	public void print(char c, int col, int row) {
		charTable[col][row] = c;

	}

	public void printString(String input, int col, int row) {

		this.setText(input.replace("\t", "	"));
		input = input.replace("\t", "	");

		for (int i = 0; i < input.length(); i++) {
			char c = input.charAt(i);

			if (col < columns()) {
				if (row < lines()) {
					print(c, col, row);
					indexTable[col][row] = i;

				}
			}
//			 else {
//				col = 0;
//				row++;
//				if (row < lines()) {
//					print(c, col, row);
//					indexTable[col][row] = i;
//				}
//			}

			col++;
			if (c == '\n') {
				row++;
				col = 0;

			}
		}
		totalTextLines = row + 1;
	}

	public void printText() {
		clearCharTable();
		clearIndexTable();
		printString(getText(), 0, 0);
	}

	public int[] inCell(Vector2D point) {
		int[] cellInd = { 0, 0 };

		Vector2D diff = point.sub(bounds.position);
		int ix = (int) (diff.getX() / getCellWidth());
		int iy = (int) (diff.getY() / getCellHeight());
		cellInd = new int[] { clamp(0, ix, columns()), clamp(0, iy, lines()) };

		return cellInd;
	}

	public void clearCharTable() {
		charTable = new char[getColumns()][getLines()];
	}

	public void clearColorTable() {
		colorTable = new int[getColumns()][getLines()];
		for (int i = 0; i < getColumns(); i++) {
			for (int j = 0; j < getLines(); j++) {
				colorTable[i][j] = 0xffffff;
			}
		}
	}

	public int[][] clearColorTable(int[][] colorTable) {

		for (int i = 0; i < colorTable.length; i++) {
			for (int j = 0; j < colorTable[0].length; j++) {
				colorTable[i][j] = 0xffffff;
			}
		}
		return colorTable;
	}

	public void clearTempColorTable() {

		for (int i = 0; i < tempColorTable.length; i++) {
			for (int j = 0; j < tempColorTable[0].length; j++) {
				tempColorTable[i][j] = 0x0;
			}
		}
	}

	public void clearInvertTable() {
		invertTable = new boolean[getColumns()][getLines()];
	}

	public void clearIndexTable() {
		indexTable = new int[getColumns()][getLines()];

	}

	public void clearAll() {
		setText("");
		clearIndexTable();
		clearCharTable();
		clearColorTable(colorTable);
		clearInvertTable();
	}

	public static HashMap<Integer, Color> colorCache = new HashMap<Integer, Color>();

	public int getTextLines() {
		return totalTextLines;
	}

	volatile int lastW, lastH;

	public int getLineLength(int lineNumber) {
		if (lineNumber < 0 || lineNumber > getTextLines()) {
			return 0;
		}
		Scanner scanner = new Scanner(getText());
		int i = 0;
		while (scanner.hasNextLine()) {
			String out = scanner.nextLine();
			if (i == lineNumber) {

				scanner.close();
				return out.length() + 1;
			}
			i++;
		}
		scanner.close();
		return 0;

//
//		// get line length of line from grid
//		int count = 0;
//		int w = columns();
//		int h = lines();
//		if(w == 0 || h == 0) {
//			w = lastW;
//			h = lastH;
//		}
//		
//		for (int i = 0; i < w; i++) {
//			if (lineNumber < h && lineNumber >= 0) {
//				char c = charTable[i][lineNumber];
//				
//				if (c != 0) {
//					count++;
//				} else {
//					break;
//				}
//			}
//		}
//		
//		return count;
	}

	// note: inclusive
	public int getLineStartIndex(int lineNumber) {
		int start = 0;

		for (int i = 0; i < lineNumber; i++) {
			start += getLineLength(i);
		}

		return start;
	}

	public char getLineEnd(int lineNumber) {
		try {
			return charTable[getLineLength(lineNumber) - 1][lineNumber];
		} catch (ArrayIndexOutOfBoundsException e) {
			return (char) 0;
		}
	}

	public int getLongestLineLength() {
		int max = 0;
		String[] lines = getText().split("\n");
		for (int j = 0; j < lines.length; j++) {
			String line = lines[j];
			max = Math.max(line.length() + 1, max);
		}
		return max;
	}

	public String getLine(int line) {
		if (line < 0 || line > lines() - 1)
			return "";
		String out = "";
		for (int i = 0; i < columns(); i++) {
			char c = charTableBuffer[i][line];
			if (c != 0) {
				out += c + "";
			} else {
				break;
			}
		}

		return out;
	}

	public void invert(int col, int line, boolean set) {
		if (col < 0 || col >= invertTable.length || line < 0 || line >= invertTable[0].length)
			return;
		invertTable[col][line % getLines()] = set;
	}

	public void colorRow(int row, int color) {
		try {
			for (int i = 0; i < columns(); i++) {
				colorTable[i][row] = color;
			}
		} catch (Exception e) {
		}
	}

	public void colorAll(int color) {
		for (int j = 0; j < colorTable[0].length; j++) {
			colorRow(j, color);
		}
	}

	public void tempColorAll(int color) {
		for (int j = 0; j < colorTable[0].length; j++) {
			tempColorRow(j, color);
		}
	}

	public void tempColorRow(int row, int color) {
		for (int i = 0; i < columns(); i++) {
			tempColorTable[i][row] = color;
		}
	}

	public void colorCell(int col, int row, int color) {
		colorTable[col][row] = color;
	}

	public void onFocus() {

	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	public String getText() {
		return text;
	}

	public void setText(Object text) {
		setText(text.toString());
	}

	public void setText(String text) {
		if (!text.equals(this.text)) {
			setChanged(true);
			this.text = text.replace("\t", "    ").replace("\r\n", "\n");
		}
		totalTextLines = (int) this.text.chars().filter(ch -> ch == '\n').count();
	}

	@Override
	public void rightClickMenuRequest() {
	}

	public static String wrap(String text, int limit) {
		// Initialize variables to track position and state
		StringBuilder result = new StringBuilder();
		int lineLength = 0;
		int lastWhitespace = -1;
		boolean lastWasNewline = false;

		// Convert text to char array for easier processing
		char[] chars = text.toCharArray();

		for (int i = 0; i < chars.length; i++) {
			char c = chars[i];

			// Handle explicit newlines
			if (c == '\n') {
				result.append(c);
				lineLength = 0;
				lastWhitespace = -1;
				lastWasNewline = true;
				continue;
			}

			// Track whitespace positions for wrapping
			if (Character.isWhitespace(c)) {
				lastWhitespace = result.length();
			}

			// Add character to result
			result.append(c);
			lineLength++;

			// Check if we need to wrap
			if (lineLength >= limit) {
				// If we found a whitespace in this line, wrap at the last whitespace
				if (lastWhitespace >= 0 && lastWhitespace > result.length() - lineLength) {
					result.insert(lastWhitespace, '\n');
					lineLength = result.length() - lastWhitespace - 1;
					lastWhitespace = -1;
				}
				// If no whitespace found, force wrap at current position
				else if (!Character.isWhitespace(c)) {
					result.insert(result.length() - 1, '\n');
					lineLength = 1;
					lastWhitespace = -1;
				}
			}

			lastWasNewline = false;
		}

		return result.toString();
	}

	public int[][] getColorTableBuffer() {
		return colorTableBuffer;
	}

	public void setColorTableBuffer(int[][] colorTableBuffer) {
		this.colorTableBuffer = colorTableBuffer;
	}

	public int getColumns() {
		return columns;
	}

	public void setColumns(int columns) {
		this.columns = columns;
	}

	public int getLines() {
		return lines;
	}

	public void setLines(int lines) {
		this.lines = lines;
	}
}
