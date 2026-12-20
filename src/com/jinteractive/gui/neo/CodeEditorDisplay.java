package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.FontMetrics;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Stack;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.TextInputCallback;

public class CodeEditorDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;

	public List<String> lines;
	String label;
	int columns;
	int rows;
	public TextInputCallback callback;
	static BasicStroke stroke = new BasicStroke(2);

	// Cursor position (line, column)
	protected int cursorLine = 0;
	protected int cursorColumn = 0;

	// Selection
	private int selectionStartLine = -1;
	private int selectionStartColumn = -1;
	private int selectionEndLine = -1;
	private int selectionEndColumn = -1;

	private static Cursor textCursor = new Cursor(Cursor.TEXT_CURSOR);
	private boolean isDragging = false;
	public String legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .:;',?![] {}\\|/><+=_-!@#~`$%^&*()\"  \n\t";

	// Word wrap
	protected boolean wordWrap = true;
	protected List<WrappedLine> wrappedLines = new ArrayList<>();

	// Undo/Redo functionality
	private Stack<EditorState> undoStack = new Stack<>();
	private Stack<EditorState> redoStack = new Stack<>();
	private static final int MAX_UNDO_HISTORY = 100;
	private boolean saveStateEnabled = true;
	
	// Syntax highlighting
	protected static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList("abstract", "boolean", "break", "byte",
			"case", "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "extends",
			"final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface",
			"long", "native", "new", "package", "private", "protected", "public", "return", "short", "static",
			"strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
			"volatile", "while", "true", "false", "null"));

	// Colors for syntax highlighting
	protected static final Color KEYWORD_COLOR = NeoTheme.ACCENT;
	protected static final Color STRING_COLOR = new Color(0xCE9178);
	protected static final Color COMMENT_COLOR = new Color(0x6A9955);
	protected static final Color NUMBER_COLOR = new Color(0xB5CEA8);
	protected static final Color DEFAULT_COLOR = NeoTheme.TEXT;

	// Right-click menu
	protected JPopupMenu contextMenu;

	float cursorTimer;
	boolean cursorBlink;

	public CodeEditorDisplay(GraphicsPanel graphicsPanel, String label, int columns, int rows, Font font) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		this.font = font;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		this.label = label;
		this.columns = columns;
		this.rows = rows;
		this.lines = new ArrayList<>();
		this.lines.add(""); // Start with one empty line
		focusable = true;

		setupContextMenu();
		updateWrappedLines();

		// Save initial state (disable to prevent recursive calls)
		saveStateEnabled = false;
		saveState();
		saveStateEnabled = true;
	}

	@Override
	public void destroy() {
		// TODO Auto-generated method stub
		graphicsPanel.removeKeyListener(this);
		graphicsPanel.removeMouseListener(this);
		super.destroy();

	}

	private void setupContextMenu() {
		contextMenu = new JPopupMenu();

		JMenuItem undoItem = new JMenuItem("Undo");
		undoItem.addActionListener(e -> undo());
		contextMenu.add(undoItem);

		JMenuItem redoItem = new JMenuItem("Redo");
		redoItem.addActionListener(e -> redo());
		contextMenu.add(redoItem);

		contextMenu.addSeparator();

		JMenuItem copyItem = new JMenuItem("Copy");
		copyItem.addActionListener(e -> copy());
		contextMenu.add(copyItem);

		JMenuItem cutItem = new JMenuItem("Cut");
		cutItem.addActionListener(e -> cut());
		contextMenu.add(cutItem);

		JMenuItem pasteItem = new JMenuItem("Paste");
		pasteItem.addActionListener(e -> paste());
		contextMenu.add(pasteItem);

		contextMenu.addSeparator();

		JMenuItem selectAllItem = new JMenuItem("Select All");
		selectAllItem.addActionListener(e -> selectAll());
		contextMenu.add(selectAllItem);

		contextMenu.addSeparator();

		JMenuItem wordWrapItem = new JMenuItem("Toggle Word Wrap");
		wordWrapItem.addActionListener(e -> toggleWordWrap());
		contextMenu.add(wordWrapItem);
	}

	// Undo/Redo functionality
	private static class EditorState {
		List<String> lines;
		int cursorLine;
		int cursorColumn;
		int selectionStartLine;
		int selectionStartColumn;
		int selectionEndLine;
		int selectionEndColumn;

		EditorState(List<String> lines, int cursorLine, int cursorColumn, int selectionStartLine,
				int selectionStartColumn, int selectionEndLine, int selectionEndColumn) {
			this.lines = new ArrayList<>(lines);
			this.cursorLine = cursorLine;
			this.cursorColumn = cursorColumn;
			this.selectionStartLine = selectionStartLine;
			this.selectionStartColumn = selectionStartColumn;
			this.selectionEndLine = selectionEndLine;
			this.selectionEndColumn = selectionEndColumn;
		}
	}

	private void saveState() {
		if (!saveStateEnabled)
			return;

		EditorState state = new EditorState(lines, cursorLine, cursorColumn, selectionStartLine, selectionStartColumn,
				selectionEndLine, selectionEndColumn);

		undoStack.push(state);

		// Limit undo history size
		if (undoStack.size() > MAX_UNDO_HISTORY) {
			undoStack.remove(0);
		}

		// Clear redo stack when new action is performed
		redoStack.clear();
	}

	public void undo() {
		if (undoStack.size() > 1) { // Keep at least one state
			// Save current state to redo stack
			EditorState currentState = new EditorState(lines, cursorLine, cursorColumn, selectionStartLine,
					selectionStartColumn, selectionEndLine, selectionEndColumn);
			redoStack.push(currentState);

			// Remove current state from undo stack
			undoStack.pop();

			// Restore previous state
			EditorState previousState = undoStack.peek();
			restoreState(previousState);
		}
	}

	public void redo() {
		if (!redoStack.isEmpty()) {
			// Save current state to undo stack
			EditorState currentState = new EditorState(lines, cursorLine, cursorColumn, selectionStartLine,
					selectionStartColumn, selectionEndLine, selectionEndColumn);
			undoStack.push(currentState);

			// Restore state from redo stack
			EditorState redoState = redoStack.pop();
			restoreState(redoState);
		}
	}

	private void restoreState(EditorState state) {
		saveStateEnabled = false;
		this.lines = new ArrayList<>(state.lines);
		this.cursorLine = state.cursorLine;
		this.cursorColumn = state.cursorColumn;
		this.selectionStartLine = state.selectionStartLine;
		this.selectionStartColumn = state.selectionStartColumn;
		this.selectionEndLine = state.selectionEndLine;
		this.selectionEndColumn = state.selectionEndColumn;
		updateWrappedLines();
		saveStateEnabled = true;
	}

	public boolean canUndo() {
		return undoStack.size() > 1;
	}

	public boolean canRedo() {
		return !redoStack.isEmpty();
	}

	public void clearUndoRedoHistory() {
		undoStack.clear();
		redoStack.clear();
		// Save initial state after clearing
		saveStateEnabled = false;
		saveState();
		saveStateEnabled = true;
	}

	public void toggleWordWrap() {
		wordWrap = !wordWrap;
		updateWrappedLines();
	}

	public void setWordWrap(boolean wordWrap) {
		this.wordWrap = wordWrap;
		updateWrappedLines();
	}

	protected void updateWrappedLines() {
		FontMetrics metrics = getTextFontMetrics();
		if (metrics == null) {
			return;
		}
		updateWrappedLines(metrics);
	}

	protected void updateWrappedLines(FontMetrics metrics) {
		wrappedLines.clear();
		if (!wordWrap) {
			for (int i = 0; i < lines.size(); i++) {
				wrappedLines.add(new WrappedLine(i, 0, lines.get(i)));
			}
			return;
		}

		int maxWidth = columns * metrics.charWidth('M');

		for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
			String line = lines.get(lineIndex);
			if (line.isEmpty()) {
				wrappedLines.add(new WrappedLine(lineIndex, 0, ""));
				continue;
			}

			List<String> segments = wrapLine(line, metrics, maxWidth);
			int segmentStart = 0;
			for (String segment : segments) {
				wrappedLines.add(new WrappedLine(lineIndex, segmentStart, segment));
				segmentStart += segment.length();
			}
		}
	}

	private List<String> wrapLine(String line, FontMetrics metrics, int maxWidth) {
		List<String> segments = new ArrayList<>();
		if (line.isEmpty()) {
			segments.add("");
			return segments;
		}

		int start = 0;
		while (start < line.length()) {
			int end = findWrapPoint(line, start, metrics, maxWidth);
			segments.add(line.substring(start, end));
			start = end;
		}

		return segments;
	}

	private int findWrapPoint(String line, int start, FontMetrics metrics, int maxWidth) {
		if (start >= line.length())
			return line.length();

		int end = line.length();
		String testString = line.substring(start, end);

		if (metrics.stringWidth(testString) <= maxWidth) {
			return end;
		}

		// Binary search for the longest substring that fits
		int low = start + 1;
		int high = end;
		int bestFit = start + 1;

		while (low <= high) {
			int mid = (low + high) / 2;
			testString = line.substring(start, mid);
			int width = metrics.stringWidth(testString);

			if (width <= maxWidth) {
				bestFit = mid;
				low = mid + 1;
			} else {
				high = mid - 1;
			}
		}

		// Try to break at a word boundary
		if (bestFit < end) {
			int wordBreak = findWordBreak(line, start, bestFit);
			if (wordBreak > start) {
				return wordBreak;
			}
		}

		return Math.max(bestFit, start + 1);
	}

	private int findWordBreak(String line, int start, int maxEnd) {
		int lastSpace = -1;
		for (int i = maxEnd - 1; i >= start; i--) {
			char c = line.charAt(i);
			if (Character.isWhitespace(c)) {
				lastSpace = i + 1;
				break;
			}
		}
		return lastSpace > start ? lastSpace : maxEnd;
	}

	public void selectAll() {
		selectionStartLine = 0;
		selectionStartColumn = 0;
		selectionEndLine = lines.size() - 1;
		selectionEndColumn = lines.get(lines.size() - 1).length();
		cursorLine = selectionEndLine;
		cursorColumn = selectionEndColumn;
	}

	public void setText(String text) {
		if (saveStateEnabled) {
			saveState();
		}
		saveStateEnabled = false;
		lines.clear();
		String[] splitLines = text.split("\n");
		for (String line : splitLines) {
			lines.add(line);
		}
		if (lines.isEmpty()) {
			lines.add("");
		}
		cursorLine = 0;
		cursorColumn = 0;
		clearSelection();
		updateWrappedLines();
		saveStateEnabled = true;
	}

	public String getText() {
		return String.join("\n", lines);
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		Font activeFont = font != null ? font : Fonts.FONT_SMALL;
		g2d.setFont(activeFont);

		int lineHeight = g2d.getFontMetrics().getHeight();
		int padding = 8;
		int maxWidth = columns * g2d.getFontMetrics().charWidth('M');

		updateWrappedLines(g2d.getFontMetrics()); // Update in case font or size changed

		int height = Math.max(rows * lineHeight, wrappedLines.size() * lineHeight) + padding * 2;
		int width = maxWidth + padding * 2;

		bounds.size.x = width;
		bounds.size.y = height;

		LabelBorder.apply(this, label);

		// Draw background
		if (isEnabled()) {
			g2d.setColor(isFocused() ? NeoTheme.PANEL_HOVER : NeoTheme.BACKGROUND);
			g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);

			// Draw border
			Stroke oldStroke = g2d.getStroke();
			g2d.setColor(isFocused() || isHovered() ? NeoTheme.ACCENT : NeoTheme.BORDER);
			g2d.setStroke(NeoTheme.BORDER_STROKE);
			g2d.drawRoundRect(1, 1, width - 2, height - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
			g2d.setStroke(oldStroke);
		} else {
			g2d.setColor(NeoTheme.PANEL);
			g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		}

		// Draw text with syntax highlighting and selection
		drawWrappedLinesWithHighlighting(g2d, padding, lineHeight);

		// Draw cursor
		if (isFocused() && cursorBlink && !hasSelection()) {
			VisualPosition visualPos = getVisualPosition(cursorLine, cursorColumn);
			if (visualPos != null) {
				WrappedLine wrappedLine = wrappedLines.get(visualPos.visualLine);
				int cursorX = padding + g2d.getFontMetrics().stringWidth(
						wrappedLine.text.substring(0, Math.min(visualPos.visualColumn, wrappedLine.text.length())));
				int cursorY = padding + visualPos.visualLine * lineHeight;
				g2d.setColor(NeoTheme.ACCENT);
				g2d.fillRect(cursorX, cursorY + 2, 2, lineHeight - 4);
			}
		}

		g2d.setFont(saveFont);
	}

	private void drawWrappedLinesWithHighlighting(Graphics2D g2d, int padding, int lineHeight) {
		for (int i = 0; i < wrappedLines.size(); i++) {
			WrappedLine wrappedLine = wrappedLines.get(i);
			int y = padding + i * lineHeight + g2d.getFontMetrics().getAscent();

			// Draw selection background for this wrapped line
			drawSelectionForWrappedLine(g2d, i, wrappedLine, padding, lineHeight);

			// Draw syntax highlighted text
			drawHighlightedLine(g2d, wrappedLine.text, padding, y, wrappedLine.logicalLine);
		}
	}

	private void drawSelectionForWrappedLine(Graphics2D g2d, int visualLineIndex, WrappedLine wrappedLine, int padding,
			int lineHeight) {
		if (!hasSelection())
			return;

		// Convert selection to visual coordinates, ordering the endpoints so a
		// right-to-left (or bottom-to-top) drag still yields start before end
		boolean anchorFirst = selectionStartLine < selectionEndLine
				|| (selectionStartLine == selectionEndLine && selectionStartColumn <= selectionEndColumn);
		VisualPosition selStart = anchorFirst ? getVisualPosition(selectionStartLine, selectionStartColumn)
				: getVisualPosition(selectionEndLine, selectionEndColumn);
		VisualPosition selEnd = anchorFirst ? getVisualPosition(selectionEndLine, selectionEndColumn)
				: getVisualPosition(selectionStartLine, selectionStartColumn);

		if (selStart == null || selEnd == null)
			return;

		if (visualLineIndex >= selStart.visualLine && visualLineIndex <= selEnd.visualLine) {
			int startCol = (visualLineIndex == selStart.visualLine) ? selStart.visualColumn : 0;
			int endCol = (visualLineIndex == selEnd.visualLine) ? selEnd.visualColumn : wrappedLine.text.length();

			if (startCol < endCol) {
				String beforeSel = wrappedLine.text.substring(0, Math.min(startCol, wrappedLine.text.length()));
				String selection = wrappedLine.text.substring(Math.min(startCol, wrappedLine.text.length()),
						Math.min(endCol, wrappedLine.text.length()));

				int selectionX = padding + g2d.getFontMetrics().stringWidth(beforeSel);
				int selectionWidth = g2d.getFontMetrics().stringWidth(selection);
				int selectionY = padding + visualLineIndex * lineHeight;

				g2d.setColor(NeoTheme.SELECTION);
				g2d.fillRect(selectionX, selectionY + 2, selectionWidth, lineHeight - 4);
			}
		}
	}

	private VisualPosition getVisualPosition(int logicalLine, int logicalColumn) {
		for (int i = 0; i < wrappedLines.size(); i++) {
			WrappedLine wrappedLine = wrappedLines.get(i);
			if (wrappedLine.logicalLine == logicalLine) {
				int segmentEnd = wrappedLine.segmentStart + wrappedLine.text.length();
				if (logicalColumn >= wrappedLine.segmentStart && logicalColumn <= segmentEnd) {
					return new VisualPosition(i, logicalColumn - wrappedLine.segmentStart);
				}
			}
		}
		return null;
	}

	private LogicalPosition getLogicalPosition(int visualLine, int visualColumn) {
		if (visualLine < 0 || visualLine >= wrappedLines.size())
			return null;

		WrappedLine wrappedLine = wrappedLines.get(visualLine);
		int logicalColumn = wrappedLine.segmentStart + Math.min(visualColumn, wrappedLine.text.length());
		return new LogicalPosition(wrappedLine.logicalLine, logicalColumn);
	}

	private void drawHighlightedLine(Graphics2D g2d, String line, int x, int y, int lineIndex) {
		if (line.isEmpty())
			return;

		int currentX = x;
		int i = 0;

		while (i < line.length()) {
			TokenInfo token = getNextToken(line, i);

			// Set color based on token type
			g2d.setColor(getTokenColor(token.type, token.text));

			// Draw the token
			g2d.drawString(token.text, currentX, y);
			currentX += g2d.getFontMetrics().stringWidth(token.text);

			i = token.endIndex;
		}
	}

	protected TokenInfo getNextToken(String line, int startIndex) {
		if (startIndex >= line.length()) {
			return new TokenInfo("", TokenType.DEFAULT, startIndex, startIndex);
		}

		char c = line.charAt(startIndex);

		// Handle strings
		if (c == '"' || c == '\'') {
			return parseString(line, startIndex, c);
		}

		// Handle comments
		if (c == '/' && startIndex + 1 < line.length()) {
			char next = line.charAt(startIndex + 1);
			if (next == '/') {
				return new TokenInfo(line.substring(startIndex), TokenType.COMMENT, startIndex, line.length());
			}
			if (next == '*') {
				return parseBlockComment(line, startIndex);
			}
		}

		// Handle numbers
		if (Character.isDigit(c)) {
			return parseNumber(line, startIndex);
		}

		// Handle identifiers and keywords
		if (Character.isLetter(c) || c == '_') {
			return parseIdentifier(line, startIndex);
		}

		// Handle single character
		return new TokenInfo(String.valueOf(c), TokenType.DEFAULT, startIndex, startIndex + 1);
	}

	protected TokenInfo parseString(String line, int startIndex, char quote) {
		int i = startIndex + 1;
		while (i < line.length() && line.charAt(i) != quote) {
			if (line.charAt(i) == '\\' && i + 1 < line.length()) {
				i++; // Skip escaped character
			}
			i++;
		}
		if (i < line.length())
			i++; // Include closing quote
		return new TokenInfo(line.substring(startIndex, i), TokenType.STRING, startIndex, i);
	}

	protected TokenInfo parseBlockComment(String line, int startIndex) {
		int i = startIndex + 2;
		while (i < line.length() - 1) {
			if (line.charAt(i) == '*' && line.charAt(i + 1) == '/') {
				i += 2;
				break;
			}
			i++;
		}
		return new TokenInfo(line.substring(startIndex, i), TokenType.COMMENT, startIndex, i);
	}

	protected TokenInfo parseNumber(String line, int startIndex) {
		int i = startIndex;
		while (i < line.length() && (Character.isDigit(line.charAt(i)) || line.charAt(i) == '.')) {
			i++;
		}
		return new TokenInfo(line.substring(startIndex, i), TokenType.NUMBER, startIndex, i);
	}

	protected TokenInfo parseIdentifier(String line, int startIndex) {
		int i = startIndex;
		while (i < line.length() && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) {
			i++;
		}
		String text = line.substring(startIndex, i);
		TokenType type = KEYWORDS.contains(text) ? TokenType.KEYWORD : TokenType.DEFAULT;
		return new TokenInfo(text, type, startIndex, i);
	}

	protected Color getTokenColor(TokenType type, String text) {
		switch (type) {
		case KEYWORD:
			return KEYWORD_COLOR;
		case STRING:
			return STRING_COLOR;
		case COMMENT:
			return COMMENT_COLOR;
		case NUMBER:
			return NUMBER_COLOR;
		default:
			return DEFAULT_COLOR;
		}
	}

	@Override
	public void think(Float delta) {
		cursorTimer += delta * 2;
		if (cursorTimer > 1) {
			cursorBlink = !cursorBlink;
			cursorTimer = 0;
		}

		if (isHovered() && isEnabled()) {
			hoverCursor = textCursor;
		}

		if (isDragging) {
			updateCursorPosition(getCamera().getWorldMouse());
			selectionEndLine = cursorLine;
			selectionEndColumn = cursorColumn;
		}
	}

	@Override
	public void onFocus() {
		// Auto-generated method stub
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			clearSelection();
			isDragging = true;
			updateCursorPosition(mouse);
			selectionStartLine = cursorLine;
			selectionStartColumn = cursorColumn;
			selectionEndLine = cursorLine;
			selectionEndColumn = cursorColumn;
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			updateCursorPosition(getCamera().getWorldMouse());
		}
		isDragging = false;
	}

	@Override
	public void mouseClicked(MouseEvent e) {
		if (e.getButton() == MouseEvent.BUTTON3 && isHovered() && isEnabled()) { // Right click
			updateContextMenuState();
			contextMenu.show(graphicsPanel, (int) e.getX(), (int) e.getY());
		}
	}

	private void updateContextMenuState() {
		// Update undo/redo menu items
		contextMenu.getComponent(0).setEnabled(canUndo());
		contextMenu.getComponent(1).setEnabled(canRedo());
	}

	@Override
	public void mousePressed(MouseEvent e) {
	}

	@Override
	public void mouseReleased(MouseEvent e) {
	}

	@Override
	public void mouseEntered(MouseEvent e) {
	}

	@Override
	public void mouseExited(MouseEvent e) {
	}

	public void onScroll(Vector2D mouse, int amount) {
	}

	public void keyTyped(KeyEvent e) {
		if (!isFocused())
			return;
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isFocused() || !isEnabled())
			return;

		if (Settings.isMac() ? e.isMetaDown() : e.isControlDown()) {
			handleControlKeys(e);
			return;
		}

		switch (e.getKeyCode()) {
		case KeyEvent.VK_BACK_SPACE:
			handleBackspace();
			break;
		case KeyEvent.VK_DELETE:
			handleDelete();
			break;
		case KeyEvent.VK_LEFT:
			moveCursorLeft(e.isShiftDown());
			break;
		case KeyEvent.VK_RIGHT:
			moveCursorRight(e.isShiftDown());
			break;
		case KeyEvent.VK_UP:
			moveCursorUp(e.isShiftDown());
			break;
		case KeyEvent.VK_DOWN:
			moveCursorDown(e.isShiftDown());
			break;
		case KeyEvent.VK_HOME:
			moveCursorHome(e.isShiftDown());
			break;
		case KeyEvent.VK_END:
			moveCursorEnd(e.isShiftDown());
			break;
		case KeyEvent.VK_ENTER:
			handleEnter(Settings.isMac() ? e.isMetaDown() : e.isControlDown(), e.isShiftDown(), e.isAltDown());
			break;
		case KeyEvent.VK_TAB:
			handleTab();
			break;
		default:
			handleTextInput(e.getKeyChar(), Settings.isMac() ? e.isMetaDown() : e.isControlDown(), e.isShiftDown(),
					e.isAltDown());
			break;
		}
	}

	private void handleControlKeys(KeyEvent e) {
		switch (e.getKeyCode()) {
		case KeyEvent.VK_A:
			selectAll();
			break;
		case KeyEvent.VK_C:
			copy();
			break;
		case KeyEvent.VK_X:
			cut();
			break;
		case KeyEvent.VK_V:
			paste();
			break;
		case KeyEvent.VK_Z:
			if (e.isShiftDown()) {
				redo();
			} else {
				undo();
			}
			break;
		case KeyEvent.VK_Y:
			redo();
			break;
		case KeyEvent.VK_ENTER:
			handleEnter(Settings.isMac() ? e.isMetaDown() : e.isControlDown(), e.isShiftDown(), e.isAltDown());
			break;
		}
	}

	private void copy() {
		if (hasSelection()) {
			String selectedText = getSelectedText();
			StringSelection selection = new StringSelection(selectedText);
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			clipboard.setContents(selection, null);
		}
	}

	private void cut() {
		if (hasSelection()) {
			saveState();
			copy();
			deleteSelection();
		}
	}

	private void paste() {
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			String text = (String) clipboard.getData(DataFlavor.stringFlavor);
			if (text != null) {
				saveState();
				if (hasSelection()) {
					deleteSelection();
				}
				insertTextAtCursor(text);
			}
		} catch (Exception ex) {
			// Handle clipboard errors silently
		}
	}

	private String getSelectedText() {
		if (!hasSelection())
			return "";

		int startLine = Math.min(selectionStartLine, selectionEndLine);
		int endLine = Math.max(selectionStartLine, selectionEndLine);

		// Fixed column calculation logic
		int startCol, endCol;
		if (selectionStartLine == selectionEndLine) {
			// Same line selection - use actual min/max of columns
			startCol = Math.min(selectionStartColumn, selectionEndColumn);
			endCol = Math.max(selectionStartColumn, selectionEndColumn);
		} else {
			// Multi-line selection - use line order to determine columns
			startCol = selectionStartLine < selectionEndLine ? selectionStartColumn : selectionEndColumn;
			endCol = selectionStartLine < selectionEndLine ? selectionEndColumn : selectionStartColumn;
		}

		if (startLine == endLine) {
			return lines.get(startLine).substring(startCol, Math.min(endCol, lines.get(startLine).length()));
		}

		StringBuilder sb = new StringBuilder();
		for (int i = startLine; i <= endLine; i++) {
			String line = lines.get(i);
			if (i == startLine) {
				sb.append(line.substring(startCol));
			} else if (i == endLine) {
				sb.append(line.substring(0, Math.min(endCol, line.length())));
			} else {
				sb.append(line);
			}
			if (i < endLine) {
				sb.append("\n");
			}
		}
		return sb.toString();
	}

	private void insertTextAtCursor(String text) {
		String[] textLines = text.split("\n");
		String currentLine = getCurrentLine();

		if (textLines.length == 1) {
			// Single line insertion
			String newLine = currentLine.substring(0, cursorColumn) + text + currentLine.substring(cursorColumn);
			lines.set(cursorLine, newLine);
			cursorColumn += text.length();
		} else {
			// Multi-line insertion
			String beforeCursor = currentLine.substring(0, cursorColumn);
			String afterCursor = currentLine.substring(cursorColumn);

			lines.set(cursorLine, beforeCursor + textLines[0]);

			for (int i = 1; i < textLines.length - 1; i++) {
				lines.add(cursorLine + i, textLines[i]);
			}

			lines.add(cursorLine + textLines.length - 1, textLines[textLines.length - 1] + afterCursor);

			cursorLine += textLines.length - 1;
			cursorColumn = textLines[textLines.length - 1].length();
		}
		updateWrappedLines();
	}

	private void handleEnter(boolean controlDown, boolean shiftDown, boolean altDown) {
		saveState();
		if (hasSelection()) {
			deleteSelection();
		}
		if ((controlDown || shiftDown || altDown) == false) {
			String currentLine = getCurrentLine();
			String beforeCursor = currentLine.substring(0, cursorColumn);
			String afterCursor = currentLine.substring(cursorColumn);

			lines.set(cursorLine, beforeCursor);
			lines.add(cursorLine + 1, afterCursor);

			cursorLine++;
			cursorColumn = 0;
			clearSelection();
			updateWrappedLines();
		}
		if (callback != null) {
			callback.onNewLine(controlDown, shiftDown, altDown);
		}
	}

	private void handleTab() {
		saveState();
		if (hasSelection()) {
			deleteSelection();
		}
		insertTextAtCursor("    "); // 4 spaces for tab
	}

	private void handleBackspace() {
		saveState();
		if (hasSelection()) {
			deleteSelection();
		} else if (cursorColumn > 0) {
			String currentLine = getCurrentLine();
			String newLine = currentLine.substring(0, cursorColumn - 1) + currentLine.substring(cursorColumn);
			lines.set(cursorLine, newLine);
			cursorColumn--;
			updateWrappedLines();
		} else if (cursorLine > 0) {
			// Join with previous line
			String currentLine = getCurrentLine();
			cursorLine--;
			cursorColumn = lines.get(cursorLine).length();
			lines.set(cursorLine, lines.get(cursorLine) + currentLine);
			lines.remove(cursorLine + 1);
			updateWrappedLines();
		}
		clearSelection();
	}

	private void handleDelete() {
		saveState();
		if (hasSelection()) {
			deleteSelection();
		} else {
			String currentLine = getCurrentLine();
			if (cursorColumn < currentLine.length()) {
				String newLine = currentLine.substring(0, cursorColumn) + currentLine.substring(cursorColumn + 1);
				lines.set(cursorLine, newLine);
				updateWrappedLines();
			} else if (cursorLine < lines.size() - 1) {
				// Join with next line
				String nextLine = lines.get(cursorLine + 1);
				lines.set(cursorLine, currentLine + nextLine);
				lines.remove(cursorLine + 1);
				updateWrappedLines();
			}
		}
		clearSelection();
	}

	private void handleTextInput(char c, boolean controlDown, boolean shiftDown, boolean altDown) {
		if (legalCharacters.contains(c + "") == false) {
			return;
		}
		if (Character.isISOControl(c) && c != '\t')
			return;
		if (callback != null) {
			callback.onType(c);
		}

		saveState();
		if (hasSelection()) {
			deleteSelection();
		}

		String currentLine = getCurrentLine();
		String newLine = currentLine.substring(0, cursorColumn) + c + currentLine.substring(cursorColumn);
		lines.set(cursorLine, newLine);
		cursorColumn++;

		cursorBlink = true;
		cursorTimer = 0;
		clearSelection();
		updateWrappedLines();
	}

	protected void updateCursorPosition(Vector2D mouse) {
		int relativeY = (int) (mouse.y - bounds.getY()) - 8; // Subtract padding
		FontMetrics metrics = getTextFontMetrics();
		if (metrics == null)
			return;

		int lineHeight = metrics.getHeight();

		int visualLine = Math.max(0, Math.min(wrappedLines.size() - 1, relativeY / lineHeight));

		if (visualLine >= wrappedLines.size())
			return;

		WrappedLine wrappedLine = wrappedLines.get(visualLine);
		int relativeX = (int) (mouse.x - bounds.getX()) - 8; // Subtract padding

		int visualColumn = 0;
		for (int i = 0; i <= wrappedLine.text.length(); i++) {
			int charWidth = metrics.stringWidth(wrappedLine.text.substring(0, i));
			if (charWidth >= relativeX) {
				visualColumn = i;
				break;
			}
		}

		if (relativeX > metrics.stringWidth(wrappedLine.text)) {
			visualColumn = wrappedLine.text.length();
		}

		LogicalPosition logicalPos = getLogicalPosition(visualLine, visualColumn);
		if (logicalPos != null) {
			cursorLine = logicalPos.line;
			cursorColumn = logicalPos.column;
		}
	}

	private void moveCursorLeft(boolean isShiftDown) {
		if (isShiftDown && !hasSelection()) {
			setSelectionStart();
		}

		if (cursorColumn > 0) {
			cursorColumn--;
		} else if (cursorLine > 0) {
			cursorLine--;
			cursorColumn = getCurrentLine().length();
		}

		if (isShiftDown) {
			setSelectionEnd();
		} else {
			clearSelection();
		}
	}

	private void moveCursorRight(boolean isShiftDown) {
		if (isShiftDown && !hasSelection()) {
			setSelectionStart();
		}

		String currentLine = getCurrentLine();
		if (cursorColumn < currentLine.length()) {
			cursorColumn++;
		} else if (cursorLine < lines.size() - 1) {
			cursorLine++;
			cursorColumn = 0;
		}

		if (isShiftDown) {
			setSelectionEnd();
		} else {
			clearSelection();
		}
	}

	private void moveCursorUp(boolean isShiftDown) {
		if (isShiftDown && !hasSelection()) {
			setSelectionStart();
		}

		VisualPosition visualPos = getVisualPosition(cursorLine, cursorColumn);
		if (visualPos != null && visualPos.visualLine > 0) {
			int targetVisualLine = visualPos.visualLine - 1;
			WrappedLine targetWrappedLine = wrappedLines.get(targetVisualLine);
			int targetColumn = Math.min(visualPos.visualColumn, targetWrappedLine.text.length());

			LogicalPosition logicalPos = getLogicalPosition(targetVisualLine, targetColumn);
			if (logicalPos != null) {
				cursorLine = logicalPos.line;
				cursorColumn = logicalPos.column;
			}
		} else if (cursorLine > 0) {
			cursorLine--;
			cursorColumn = Math.min(cursorColumn, getCurrentLine().length());
		}

		if (isShiftDown) {
			setSelectionEnd();
		} else {
			clearSelection();
		}
	}

	private void moveCursorDown(boolean isShiftDown) {
		if (isShiftDown && !hasSelection()) {
			setSelectionStart();
		}

		VisualPosition visualPos = getVisualPosition(cursorLine, cursorColumn);
		if (visualPos != null && visualPos.visualLine < wrappedLines.size() - 1) {
			int targetVisualLine = visualPos.visualLine + 1;
			WrappedLine targetWrappedLine = wrappedLines.get(targetVisualLine);
			int targetColumn = Math.min(visualPos.visualColumn, targetWrappedLine.text.length());

			LogicalPosition logicalPos = getLogicalPosition(targetVisualLine, targetColumn);
			if (logicalPos != null) {
				cursorLine = logicalPos.line;
				cursorColumn = logicalPos.column;
			}
		} else if (cursorLine < lines.size() - 1) {
			cursorLine++;
			cursorColumn = Math.min(cursorColumn, getCurrentLine().length());
		}

		if (isShiftDown) {
			setSelectionEnd();
		} else {
			clearSelection();
		}
	}

	private void moveCursorHome(boolean isShiftDown) {
		if (isShiftDown && !hasSelection()) {
			setSelectionStart();
		}

		VisualPosition visualPos = getVisualPosition(cursorLine, cursorColumn);
		if (visualPos != null && wordWrap) {
			// Move to start of wrapped line
			WrappedLine wrappedLine = wrappedLines.get(visualPos.visualLine);
			cursorColumn = wrappedLine.segmentStart;
		} else {
			// Move to start of logical line
			cursorColumn = 0;
		}

		if (isShiftDown) {
			setSelectionEnd();
		} else {
			clearSelection();
		}
	}

	private void moveCursorEnd(boolean isShiftDown) {
		if (isShiftDown && !hasSelection()) {
			setSelectionStart();
		}

		VisualPosition visualPos = getVisualPosition(cursorLine, cursorColumn);
		if (visualPos != null && wordWrap) {
			// Move to end of wrapped line
			WrappedLine wrappedLine = wrappedLines.get(visualPos.visualLine);
			cursorColumn = wrappedLine.segmentStart + wrappedLine.text.length();
		} else {
			// Move to end of logical line
			cursorColumn = getCurrentLine().length();
		}

		if (isShiftDown) {
			setSelectionEnd();
		} else {
			clearSelection();
		}
	}

	private String getCurrentLine() {
		if (cursorLine >= 0 && cursorLine < lines.size()) {
			return lines.get(cursorLine);
		}
		return "";
	}

	private boolean hasSelection() {
		return selectionStartLine != -1 && selectionEndLine != -1
				&& !(selectionStartLine == selectionEndLine && selectionStartColumn == selectionEndColumn);
	}

	private void setSelectionStart() {
		selectionStartLine = cursorLine;
		selectionStartColumn = cursorColumn;
	}

	private void setSelectionEnd() {
		selectionEndLine = cursorLine;
		selectionEndColumn = cursorColumn;
	}

	private void clearSelection() {
		selectionStartLine = -1;
		selectionStartColumn = -1;
		selectionEndLine = -1;
		selectionEndColumn = -1;
	}

	private void deleteSelection() {
		if (!hasSelection())
			return;

		int startLine = Math.min(selectionStartLine, selectionEndLine);
		int endLine = Math.max(selectionStartLine, selectionEndLine);

		// Fixed column calculation logic
		int startCol, endCol;
		if (selectionStartLine == selectionEndLine) {
			// Same line selection - use actual min/max of columns
			startCol = Math.min(selectionStartColumn, selectionEndColumn);
			endCol = Math.max(selectionStartColumn, selectionEndColumn);
		} else {
			// Multi-line selection - use line order to determine columns
			startCol = selectionStartLine < selectionEndLine ? selectionStartColumn : selectionEndColumn;
			endCol = selectionStartLine < selectionEndLine ? selectionEndColumn : selectionStartColumn;
		}

		if (startLine == endLine) {
			// Single line deletion
			String line = lines.get(startLine);
			String newLine = line.substring(0, startCol) + line.substring(Math.min(endCol, line.length()));
			lines.set(startLine, newLine);
		} else {
			// Multi-line deletion
			String firstLine = lines.get(startLine).substring(0, startCol);
			String lastLine = lines.get(endLine).substring(Math.min(endCol, lines.get(endLine).length()));

			// Remove lines in between
			for (int i = endLine; i > startLine; i--) {
				lines.remove(i);
			}

			// Combine first and last parts
			lines.set(startLine, firstLine + lastLine);
		}

		cursorLine = startLine;
		cursorColumn = startCol;
		clearSelection();
		updateWrappedLines();
	}

	public void keyReleased(KeyEvent e) {
	
	}

	// Helper classes for syntax highlighting
	protected static class TokenInfo {
		public String text;
		public TokenType type;
		public int startIndex;
		public int endIndex;

		public TokenInfo(String text, TokenType type, int startIndex, int endIndex) {
			this.text = text;
			this.type = type;
			this.startIndex = startIndex;
			this.endIndex = endIndex;
		}
	}

	protected enum TokenType {
		KEYWORD, STRING, COMMENT, NUMBER, DEFAULT
	}

	// Helper classes for word wrap
	protected static class WrappedLine {
		public int logicalLine; // Which original line this segment belongs to
		public int segmentStart; // Character offset within the original line
		public String text; // The wrapped segment text

		public WrappedLine(int logicalLine, int segmentStart, String text) {
			this.logicalLine = logicalLine;
			this.segmentStart = segmentStart;
			this.text = text;
		}
	}

	private static class VisualPosition {
		int visualLine; // Line index in the wrapped display
		int visualColumn; // Column within the wrapped line

		VisualPosition(int visualLine, int visualColumn) {
			this.visualLine = visualLine;
			this.visualColumn = visualColumn;
		}
	}

	private static class LogicalPosition {
		int line; // Line index in the original text
		int column; // Column within the original line

		LogicalPosition(int line, int column) {
			this.line = line;
			this.column = column;
		}
	}

	@Override
	public Object getValue() {
		return getText();
	}

	private FontMetrics getTextFontMetrics() {
		if (graphicsPanel == null)
			return null;
		Font activeFont = Fonts.FONT_SMALL;
		if (font != null) {
			activeFont = font;
		}
		return graphicsPanel.getFontMetrics(activeFont);
	}

	@Override
	public void setValue(Object value) {
		setText(value.toString());
	}
}
