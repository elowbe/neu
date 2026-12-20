package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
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
import com.jinteractive.gui.neo.NeoTheme;

public class ExpandableCodeEditorDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;

	public List<String> lines;
	String label;
	int columns;
	int rows;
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
	private boolean wordWrap = true;
	private List<WrappedLine> wrappedLines = new ArrayList<>();

	// Undo/Redo functionality
	private Stack<EditorState> undoStack = new Stack<>();
	private Stack<EditorState> redoStack = new Stack<>();
	private static final int MAX_UNDO_HISTORY = 100;
	private boolean saveStateEnabled = true;

	// Expansion functionality
	private boolean isExpanded = false;
	private float expansionProgress = 0.0f;
	private static final float EXPANSION_SPEED = 8.0f;
	private int compactRows = 1; // Show only one line when collapsed
	private int originalRows;
	private boolean animateExpansion = true;
	private boolean autoExpandBasedOnContent = true; // New flag for auto-expansion
	private int charWidth;
	private int charHeight;

	// Right-click menu
	protected JPopupMenu contextMenu;

	float cursorTimer;
	boolean cursorBlink;

	// Obscured (password-like) rendering
	private boolean obscured = false;
	private char obscureChar = '\u2022'; // Bullet character

	public ExpandableCodeEditorDisplay(GraphicsPanel graphicsPanel, String label, int columns, int rows, Font font) {
		this(graphicsPanel, label, columns, rows, font, rows, true);
	}

	public ExpandableCodeEditorDisplay(GraphicsPanel graphicsPanel, String label, int columns, int rows, Font font,
			int compactRows, boolean animateExpansion) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		this.font = font;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		this.label = label;
		this.columns = columns;
		this.rows = rows;
		this.originalRows = rows;
		this.compactRows = Math.min(compactRows, rows);
		this.animateExpansion = animateExpansion;
		this.lines = new ArrayList<>();
		this.lines.add(""); // Start with one empty line
		focusable = true;
		updateCharacterMetrics(graphicsPanel.getFontMetrics(font));
		updateBounds();

		setupContextMenu();
		updateWrappedLines();

		// Save initial state (disable to prevent recursive calls)
		saveStateEnabled = false;
		saveState();
		saveStateEnabled = true;
	}

	public void setCompactRows(int compactRows) {
		this.compactRows = Math.min(compactRows, originalRows);
	}

	public void setAnimateExpansion(boolean animate) {
		this.animateExpansion = animate;
	}

	public void setAutoExpandBasedOnContent(boolean autoExpand) {
		this.autoExpandBasedOnContent = autoExpand;
		updateExpansionState();
	}

	public boolean isAutoExpandBasedOnContent() {
		return autoExpandBasedOnContent;
	}

	public int getRequiredRows() {
		return calculateRequiredRows();
	}

	public int getDisplayRows() {
		if (!animateExpansion) {
			return isExpanded ? originalRows : compactRows;
		}

		// Smooth interpolation between compact and full size
		float progress = Math.max(0.0f, Math.min(1.0f, expansionProgress));
		return (int) (compactRows + (originalRows - compactRows) * progress);
	}

	public boolean isExpanded() {
		return isExpanded;
	}

	public void expand() {
		if (!isExpanded) {
			isExpanded = true;
			if (!animateExpansion) {
				expansionProgress = 1.0f;
			}
		}
	}

	public void collapse() {
		if (isExpanded) {
			isExpanded = false;
			if (!animateExpansion) {
				expansionProgress = 0.0f;
			}
		}
	}

	public void toggleExpansion() {
		if (isExpanded) {
			collapse();
		} else {
			expand();
		}
	}

	private int getCurrentDisplayRows() {
		if (!animateExpansion) {
			return isExpanded ? originalRows : compactRows;
		}

		// Smooth interpolation between compact and full size
		float progress = Math.max(0.0f, Math.min(1.0f, expansionProgress));
		return (int) (compactRows + (originalRows - compactRows) * progress);
	}

	private void updateExpansionState() {
		if (!autoExpandBasedOnContent)
			return;

		// Ensure wrapped lines are up to date before calculating required rows
		updateWrappedLines();

		// Calculate required rows based on content
		int requiredRows = calculateRequiredRows();

		// When expanded and focused, always ensure we show all content
		if (isExpanded && isFocused()) {
			originalRows = requiredRows;
		} else {
			// Update originalRows if needed (for dynamic sizing)
			if (requiredRows > originalRows) {
				originalRows = requiredRows;
			}
		}

		// Check if content requires expansion
		boolean needsExpansion = false;

		// Check if we have more than one line
		if (lines.size() > 1) {
			needsExpansion = true;
		} else if (lines.size() == 1 && !lines.get(0).isEmpty()) {
			// Check if single line is too long for compact display
			Graphics2D g2d = (Graphics2D) graphicsPanel.getGraphics();
			if (g2d != null) {
				g2d.setFont(font);
				int maxWidth = columns * charWidth;
				int textWidth = lines.get(0).length() * charWidth;
				if (textWidth > maxWidth) {
					needsExpansion = true;
				}
			}
		}

		// Auto-expand if needed and focused, or collapse if not focused
		if (needsExpansion && isFocused()) {
			if (!isExpanded) {
				expand();
			}
		} else if (!isFocused()) {
			if (isExpanded) {
				collapse();
			}
		}
	}

	private int calculateRequiredRows() {
		if (lines.isEmpty()) {
			return 1; // Minimum one row
		}

		// Use the existing wrappedLines list which is already calculated
		// This is more efficient and consistent with the display logic
		return Math.max(1, wrappedLines.size());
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

		JMenuItem expandItem = new JMenuItem("Expand/Collapse");
		expandItem.addActionListener(e -> toggleExpansion());
		contextMenu.add(expandItem);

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
		wrappedLines.clear();
		if (!wordWrap) {
			// Simple case - no wrapping, just add each line as-is
			for (int i = 0; i < lines.size(); i++) {
				wrappedLines.add(new WrappedLine(i, 0, lines.get(i)));
			}
		} else {
			Graphics2D g2d = (Graphics2D) graphicsPanel.getGraphics();
			if (g2d == null)
				return;

			g2d.setFont(font);
			// Use fixed character width for consistent wrapping
			int maxWidth = columns * charWidth;

			for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
				String line = lines.get(lineIndex);
				if (line.isEmpty()) {
					wrappedLines.add(new WrappedLine(lineIndex, 0, ""));
					continue;
				}

				// Simple wrapping for performance
				List<String> segments = wrapLineSimple(line, g2d, maxWidth);
				int segmentStart = 0;
				for (String segment : segments) {
					wrappedLines.add(new WrappedLine(lineIndex, segmentStart, segment));
					segmentStart += segment.length();
				}
			}
		}
	}

	private List<String> wrapLineSimple(String line, Graphics2D g2d, int maxWidth) {
		List<String> segments = new ArrayList<>();
		if (line.isEmpty()) {
			segments.add("");
			return segments;
		}

		// Simple character-based wrapping for performance
		int start = 0;
		while (start < line.length()) {
			int end = Math.min(start + columns, line.length());
			segments.add(line.substring(start, end));
			start = end;
		}

		return segments;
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
		updateExpansionState();
	}

	public String getText() {
		return String.join("\n", lines);
	}

	private void updateCharacterMetrics(FontMetrics metrics) {
		charWidth = Math.max(1, metrics.charWidth('M'));
		charHeight = Math.max(1, metrics.getHeight());
	}

	private void updateBounds() {
		int padding = 8;
		bounds.size.x = columns * charWidth + padding * 2;
		bounds.size.y = boxHeight(getCurrentDisplayRows());
	}

	/** Box height for the given rows; never shorter than the shared single-line control height. */
	private int boxHeight(int displayRows) {
		return Math.max(NeoTheme.CONTROL_HEIGHT, displayRows * charHeight + 16);
	}

	/** Space above the first line of text, centering a single line in a control-height box. */
	private int textTop(int displayRows) {
		return (boxHeight(displayRows) - displayRows * charHeight) / 2;
	}

	@Override
	public void draw(Graphics2D g2d) {

		Font saveFont = g2d.getFont();

		g2d.setFont(font);
		updateCharacterMetrics(g2d.getFontMetrics());
		int lineHeight = charHeight;
		int padding = 8;
		int maxWidth = columns * charWidth;

		updateWrappedLines(); // Update in case font or size changed

		int currentDisplayRows = getCurrentDisplayRows();
		int height = boxHeight(currentDisplayRows);
		int width = maxWidth + padding * 2;
		int textShift = textTop(currentDisplayRows) - padding;

		bounds.size.x = width;
		bounds.size.y = height;

		LabelBorder.apply(this, label);

		// Draw background
		if (isEnabled()) {
			// Slightly different color when collapsed to indicate interactive nature
			Color bgColor;
			if (isFocused()) {
				bgColor = NeoTheme.PANEL_HOVER;
			} else if (!isExpanded && wrappedLines.size() > compactRows) {
				bgColor = NeoTheme.PANEL_HOVER;
			} else {
				bgColor = NeoTheme.BACKGROUND;
			}
			g2d.setColor(bgColor);
			g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);

			Stroke oldStroke = g2d.getStroke();
			g2d.setColor(isFocused() ? NeoTheme.ACCENT : NeoTheme.BORDER);
			g2d.setStroke(NeoTheme.BORDER_STROKE);
			g2d.drawRoundRect(1, 1, width - 2, height - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
			g2d.setStroke(oldStroke);
		} else {
			g2d.setColor(NeoTheme.PANEL);
			g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		}

		// Create clipping area for text content
		g2d.translate(0, textShift);
		g2d.setClip(padding, padding, width - 2 * padding, currentDisplayRows * lineHeight);

		// Draw text with selection
		drawWrappedLines(g2d, padding, lineHeight, currentDisplayRows);

		// Draw cursor (if expanded, or if single line, or if focused)
		if (isFocused() && cursorBlink && !hasSelection()) {
			VisualPosition visualPos = getVisualPosition(cursorLine, cursorColumn);
			if (visualPos != null && visualPos.visualLine < currentDisplayRows) {
				WrappedLine wrappedLine = wrappedLines.get(visualPos.visualLine);
				int cursorX = padding + calculateCharacterPosition(wrappedLine.text, visualPos.visualColumn, g2d);
				int cursorY = padding + visualPos.visualLine * lineHeight;
				g2d.setColor(NeoTheme.ACCENT);
				g2d.fillRect(cursorX, cursorY + 2, 2, lineHeight - 4);
			}
		}

		// Draw expansion indicator at bottom right if collapsed and there's more
		// content
//		if (!isExpanded
//				&& (lines.size() > 1 || (lines.size() == 1 && !lines.get(0).isEmpty() && wrappedLines.size() > 1))) {
//			g2d.setClip(null); // Remove clipping for indicator
//			g2d.setColor(Colors.white);
//			String indicator;
//			if (lines.size() > 1) {
//				indicator = "+ " + (lines.size() - 1) + " more lines";
//			} else {
//				indicator = "...";
//			}
//			int indicatorWidth = indicator.length() * charWidth;
//			
//			g2d.drawString(indicator, width - indicatorWidth - padding, height );
//			
//			
//		
//		}

		g2d.setClip(null); // Restore clipping
		g2d.translate(0, -textShift);
		g2d.setFont(saveFont);
	}

	private void drawWrappedLines(Graphics2D g2d, int padding, int lineHeight, int maxLines) {
		int linesToShow = Math.min(wrappedLines.size(), maxLines);

		// When collapsed and showing only one line, show a preview of the content
		if (!isExpanded && maxLines == 1 && lines.size() > 1) {
			// Show first line with ellipsis if there are more lines
			String previewText = lines.get(0);
			if (lines.size() > 1) {
				previewText += " ...";
			}
			drawTextCharacterByCharacter(g2d, previewText, padding, padding + charHeight - 4); // Approximate ascent
		} else {
			// Draw each line character by character for proper zooming
			for (int i = 0; i < linesToShow; i++) {
				try {
					WrappedLine wrappedLine = wrappedLines.get(i);
					int y = padding + i * lineHeight + charHeight - 4; // Approximate ascent

					// Draw selection background for this wrapped line
					drawSelectionForWrappedLine(g2d, i, wrappedLine, padding, lineHeight);

					// Draw text character by character
					drawTextCharacterByCharacter(g2d, wrappedLine.text, padding, y);
				} catch (Exception e) {
					// Handle any exceptions silently
				}
			}
		}
	}

	private void drawTextCharacterByCharacter(Graphics2D g2d, String text, int startX, int y) {
		if (text == null || text.isEmpty())
			return;

		g2d.setColor(NeoTheme.TEXT);
		int x = startX;

		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);

			// Skip null characters
			if (c == 0)
				continue;

			// Draw the character (or an obscuring glyph) at its specific position
			if (obscured) {
				g2d.drawString(String.valueOf(obscureChar), x, y);
			} else {
				g2d.drawString(String.valueOf(c), x, y);
			}

			// Move to next character position using fixed width
			x += charWidth;
		}
	}

	private int calculateCharacterPosition(String text, int column, Graphics2D g2d) {
		if (text == null || text.isEmpty() || column <= 0)
			return 0;

		// Use fixed character width for consistent positioning
		return Math.min(column, text.length()) * charWidth;
	}

	private int findClosestCharacterPosition(String text, int targetX, Graphics2D g2d) {
		if (text == null || text.isEmpty())
			return 0;

		// Use fixed character width for consistent positioning
		int charPosition = targetX / charWidth;
		return Math.max(0, Math.min(charPosition, text.length()));
	}

	private void drawSelectionForWrappedLine(Graphics2D g2d, int visualLineIndex, WrappedLine wrappedLine, int padding,
			int lineHeight) {
		if (!hasSelection())
			return;

		// Order the endpoints so a right-to-left (or bottom-to-top) drag still
		// yields start before end
		boolean anchorFirst = selectionStartLine < selectionEndLine
				|| (selectionStartLine == selectionEndLine && selectionStartColumn <= selectionEndColumn);
		int startLine = anchorFirst ? selectionStartLine : selectionEndLine;
		int startColumn = anchorFirst ? selectionStartColumn : selectionEndColumn;
		int endLine = anchorFirst ? selectionEndLine : selectionStartLine;
		int endColumn = anchorFirst ? selectionEndColumn : selectionStartColumn;

		if (wrappedLine.logicalLine >= startLine && wrappedLine.logicalLine <= endLine) {
			int selectionY = padding + visualLineIndex * lineHeight;

			// Selection bounds within this wrapped segment, in segment-local columns
			int selectionStartCol = 0;
			int selectionEndCol = wrappedLine.text.length();
			if (wrappedLine.logicalLine == startLine)
				selectionStartCol = startColumn - wrappedLine.segmentStart;
			if (wrappedLine.logicalLine == endLine)
				selectionEndCol = endColumn - wrappedLine.segmentStart;

			// Ensure valid bounds
			selectionStartCol = Math.max(0, Math.min(selectionStartCol, wrappedLine.text.length()));
			selectionEndCol = Math.max(selectionStartCol, Math.min(selectionEndCol, wrappedLine.text.length()));

			if (selectionStartCol < selectionEndCol) {
				int selectionX = padding + selectionStartCol * charWidth;
				int selectionWidth = (selectionEndCol - selectionStartCol) * charWidth;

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

		// Handle expansion animation
		if (animateExpansion) {
			if (isExpanded && expansionProgress < 1.0f) {
				expansionProgress = Math.min(1.0f, expansionProgress + delta * EXPANSION_SPEED);
			} else if (!isExpanded && expansionProgress > 0.0f) {
				expansionProgress = Math.max(0.0f, expansionProgress - delta * EXPANSION_SPEED);
			}
		}

		// Update expansion state for dynamic sizing (similar to InputDisplay)
		if (autoExpandBasedOnContent) {
			updateExpansionState();
		}

		if (isDragging) {
			updateCursorPosition(getCamera().getWorldMouse());
			selectionEndLine = cursorLine;
			selectionEndColumn = cursorColumn;
		}
	}

	@Override
	public void onFocus() {
		updateExpansionState();
	}

	public void onBlur() {
		updateExpansionState();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			// Update expansion state on click
			updateExpansionState();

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
		if (isHovered() && button == ButtonType.LEFT && isEnabled() && isExpanded) {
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
		if (contextMenu.getComponent(8) instanceof JMenuItem) {
			// Update expand/collapse menu item text
			JMenuItem expandItem = (JMenuItem) contextMenu.getComponent(8); // Adjust index if needed
			expandItem.setText(isExpanded ? "Collapse" : "Expand");
		}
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

		// Update expansion state on key press
		updateExpansionState();

		if (Settings.isMac() ? e.isMetaDown() : e.isControlDown()) {
			handleControlKeys(e);
			return;

		}

		switch (e.getKeyCode()) {
		case KeyEvent.VK_ESCAPE:
			if (isExpanded) {
				collapse();
			}
			break;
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

	private boolean handleControlKeys(KeyEvent e) {
		switch (e.getKeyCode()) {
		case KeyEvent.VK_A:
			selectAll();
			return true;
		case KeyEvent.VK_C:
			copy();
			return true;
		case KeyEvent.VK_X:
			cut();
			return true;
		case KeyEvent.VK_V:
			paste();
			return true;
		case KeyEvent.VK_Z:
			if (e.isShiftDown()) {
				redo();
			} else {
				undo();
			}
			return true;
		case KeyEvent.VK_Y:
			redo();
			return true;
		}
		return false;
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
			String line = lines.get(startLine);
			return line.substring(startCol, Math.min(endCol, line.length()));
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
			updateExpansionState();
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
		updateExpansionState();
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
		updateExpansionState();
	}

	private void handleTextInput(char c, boolean controlDown, boolean shiftDown, boolean altDown) {
		if (legalCharacters.contains(c + "") == false) {
			return;
		}
		if (Character.isISOControl(c) && c != '\t')
			return;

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
		updateExpansionState();
	}

	protected void updateCursorPosition(Vector2D mouse) {
		// Allow cursor movement when expanded OR when there's only one line
		if (!isExpanded && lines.size() > 1)
			return; // Don't update cursor position when collapsed and multiple lines

		int relativeY = (int) (mouse.y - bounds.getY()) - textTop(getCurrentDisplayRows());
		Graphics2D g2d = (Graphics2D) graphicsPanel.getGraphics();
		if (g2d == null)
			return;

		g2d.setFont(font);
		int lineHeight = charHeight;

		int visualLine = Math.max(0, Math.min(wrappedLines.size() - 1, relativeY / lineHeight));

		if (visualLine >= wrappedLines.size())
			return;

		WrappedLine wrappedLine = wrappedLines.get(visualLine);
		int relativeX = (int) (mouse.x - bounds.getX()) - 8; // Subtract padding

		// Find the closest character position based on mouse X
		int visualColumn = findClosestCharacterPosition(wrappedLine.text, relativeX, g2d);
		visualColumn = Math.max(0, Math.min(visualColumn, wrappedLine.text.length()));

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

	// Helper classes for word wrap
	private static class WrappedLine {
		int logicalLine; // Which original line this segment belongs to
		int segmentStart; // Character offset within the original line
		String text; // The wrapped segment text

		WrappedLine(int logicalLine, int segmentStart, String text) {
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

	@Override
	public void setValue(Object value) {
		setText(value.toString());
	}

	@Override
	public void destroy() {
		graphicsPanel.removeKeyListener(this);
		graphicsPanel.removeMouseListener(this);
		super.destroy();
	}

	// Obscure API
	public void setObscured(boolean obscured) {
		this.obscured = obscured;
	}

	public boolean isObscured() {
		return obscured;
	}

	public void setObscureChar(char obscureChar) {
		this.obscureChar = obscureChar;
	}
}
