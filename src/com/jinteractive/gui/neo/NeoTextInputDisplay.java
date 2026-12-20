package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.TextInputCallback;

public class NeoTextInputDisplay extends Display implements KeyListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;
	String displayText;
	public String text = "";
	String label;
	int columns;
	public TextInputCallback callback;
	static BasicStroke stroke = new BasicStroke(3);
	int cursor;
	public String legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .:;',?![] {}\\|/><+=_-!@#~`$%^&*()\"  ";
	private int selectionStart = -1;
	private int selectionEnd = -1;
	private int maxLength = -1; // -1 means no limit
	private static Cursor textCursor = new Cursor(Cursor.TEXT_CURSOR);
	private boolean isDragging = false;
	
	// Undo/Redo functionality
	private List<TextState> undoHistory = new ArrayList<>();
	private int undoIndex = -1;
	private static final int MAX_UNDO_HISTORY = 100;
	
	private static class TextState {
		String text;
		int cursor;
		int selectionStart;
		int selectionEnd;
		
		TextState(String text, int cursor, int selectionStart, int selectionEnd) {
			this.text = text;
			this.cursor = cursor;
			this.selectionStart = selectionStart;
			this.selectionEnd = selectionEnd;
		}
	}
	public NeoTextInputDisplay(GraphicsPanel graphicsPanel, String label, int columns, Font font) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		this.font = font;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		this.label = label;
		this.columns = columns;
		this.displayText = createSpaces(columns);
		focusable = true;
		
		// Initialize undo history with initial state
		saveToHistory();
	}

	// Alternative constructor with clearer naming for placeholder
	public static NeoTextInputDisplay withPlaceholder(GraphicsPanel graphicsPanel, String placeholder, int columns, Font font) {
		return new NeoTextInputDisplay(graphicsPanel, placeholder, columns, font);
	}

	public void selectAll() {
		selectionStart = 0;
		selectionEnd = text.length();
		cursor = text.length();
	}

	private static String createSpaces(int length) {
		if (length < 0) {
			throw new IllegalArgumentException("Length must be non-negative");
		}
		return " ".repeat(length);
	}

	private static String padRight(String input, int totalLength) {
		if (totalLength < 0) {
			throw new IllegalArgumentException("Total length must be non-negative");
		}
		if (input == null) {
			input = "";
		}
		if (input.length() >= totalLength) {
			return input;
		}
		return input + createSpaces(totalLength - input.length());
	}

	public void setText(String text) {
		this.text = text;
		cursor = Math.min(cursor, text.length());
		clearSelection();
		saveToHistory();
	}

	public void setPlaceholder(String placeholder) {
		this.label = placeholder;
	}

	public String getPlaceholder() {
		return this.label;
	}

	@Override
	public void draw(Graphics2D g2d) {
		displayText = padRight(text, columns);
		Font saveFont = g2d.getFont();
		g2d.setFont(font);
		int padding = 3;
		
		// Calculate width based on either display text or placeholder (whichever is longer)
		int textWidth = g2d.getFontMetrics().stringWidth(displayText);
		int placeholderWidth = (label != null && !label.trim().isEmpty()) ? 
			g2d.getFontMetrics().stringWidth(label) : 0;
		int width = Math.max(textWidth, placeholderWidth) + padding * 2;
		int height = g2d.getFontMetrics().getHeight();

		bounds.size.x = width;
		bounds.size.y = height;

		// Draw background
		if (isEnabled()) {
			g2d.setColor(isHovered() || isFocused() ? Colors.white : Colors.black);
			g2d.fillRoundRect(0, 0, width, height, 12, 12);

			// Draw border
			Stroke oldStroke = g2d.getStroke();

			g2d.setColor(Colors.white);

			g2d.setStroke(stroke);
			g2d.drawRoundRect(0, 0, width, height, 12, 12);

			g2d.setStroke(oldStroke);

		} else {
			g2d.setColor(Colors.darkgray);
			g2d.fillRoundRect(0, 0, width, height, 12, 12);
		}
		if (!isEnabled()) {
			g2d.setColor(Colors.white);
		}
		
		// Draw placeholder or text with selection
		if (text.isEmpty() && label != null && !label.trim().isEmpty()) {
			drawPlaceholder(g2d, padding, height);
		} else {
			drawTextWithSelection(g2d, padding, height);
		}

		// Draw cursor
		if (isFocused() && cursorBlink && (selectionStart == -1 || selectionStart == selectionEnd)) {
			cursor = Math.max(0, Math.min(cursor, text.length()));
			int cursorX;
			if (text.isEmpty()) {
				cursorX = padding; // Place cursor at the beginning when text is empty
			} else {
				cursorX = g2d.getFontMetrics().stringWidth(text.substring(0, cursor)) + padding;
			}
			g2d.setColor(Colors.gray);
			g2d.fillRect(cursorX, 4, 2, height - 6);
		}

		g2d.setFont(saveFont);
	}

	private void drawTextWithSelection(Graphics2D g2d, int padding, int height) {
		Color textColor = isHovered() || isFocused() ? Colors.black : Colors.white;
		if (!isEnabled()) {
			textColor = Colors.white;
		}

		if (selectionStart == -1 || selectionStart == selectionEnd) {
			// No selection, draw all text normally
			g2d.setColor(textColor);
			g2d.drawString(displayText, padding, height - g2d.getFontMetrics().getDescent());
		} else {
			int start = Math.min(selectionStart, selectionEnd);
			int end = Math.max(selectionStart, selectionEnd);

			// Draw non-selected text before selection
			g2d.setColor(textColor);
			String beforeSelection = text.substring(0, start);
			g2d.drawString(beforeSelection, padding, height - g2d.getFontMetrics().getDescent());

			// Draw selected text
			String selectedText = text.substring(start, end);
			int selectedX = padding + g2d.getFontMetrics().stringWidth(beforeSelection);
			int selectedWidth = g2d.getFontMetrics().stringWidth(selectedText);
			g2d.setColor(Colors.gray);
			g2d.fillRoundRect(selectedX, 2, selectedWidth, height - 4, 8, 8);
			g2d.drawRoundRect(selectedX, 2, selectedWidth, height - 4, 8, 8);
			g2d.setColor(Colors.white);
			g2d.drawString(selectedText, selectedX, height - g2d.getFontMetrics().getDescent());

			// Draw non-selected text after selection
			g2d.setColor(textColor);
			String afterSelection = text.substring(end);
			int afterX = selectedX + selectedWidth;
			g2d.drawString(afterSelection, afterX, height - g2d.getFontMetrics().getDescent());
		}
	}

	private void drawPlaceholder(Graphics2D g2d, int padding, int height) {
		Color placeholderColor;
		if (isEnabled()) {
			if (isFocused()) {
				// More transparent when focused so cursor is clearly visible
				if (isHovered()) {
					placeholderColor = new Color(180, 180, 180); // Very light gray on white background
				} else {
					placeholderColor = new Color(100, 100, 100); // Medium gray on black background
				}
			} else if (isHovered()) {
				placeholderColor = new Color(128, 128, 128); // Gray on white background
			} else {
				placeholderColor = new Color(160, 160, 160); // Lighter gray on black background
			}
		} else {
			placeholderColor = new Color(120, 120, 120); // Darker gray when disabled
		}
		
		g2d.setColor(placeholderColor);
		g2d.drawString(label, padding, height - g2d.getFontMetrics().getDescent());
	}

	float cursorTimer;
	boolean cursorBlink;

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		cursorTimer += delta * 2;
		if (cursorTimer > 1) {
			cursorBlink = !cursorBlink;
			cursorTimer = 0;
		}
		if (isHovered() && isEnabled()) {
			if (isFocused()) {
				hoverCursor = textCursor;
			} else {
				hoverCursor = graphicsPanel.getHand();
			}
		}
		if (isDragging) {
			updateCursorPosition(getCamera().getWorldMouse());
			selectionEnd = cursor;
		}
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub

	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		clearSelection();
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {

			isDragging = true;
			updateCursorPosition(mouse);
			selectionStart = cursor;
			selectionEnd = cursor;
		} else {

		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {

			updateCursorPosition(getCamera().getWorldMouse());
		}
		isDragging = false;
	}

	public void onScroll(Vector2D mouse, int amount) {

	}

	public void keyTyped(KeyEvent e) {
		if (isFocused() == false)
			return;
	}

	public void setMaxLength(int maxLength) {
		this.maxLength = maxLength;
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isFocused() || !isEnabled())
			return;

		switch (e.getKeyCode()) {
		case KeyEvent.VK_BACK_SPACE:
			handleBackspace();
			break;
		case KeyEvent.VK_LEFT:
			moveCursorLeft(e.isShiftDown());
			break;
		case KeyEvent.VK_RIGHT:
			moveCursorRight(e.isShiftDown());
			break;
		case KeyEvent.VK_ENTER:
			if (callback != null) {
				callback.act(text + "");
			}
			break;
		default:
			handleTextInput(e.getKeyChar());
			break;
		}
		if (e.isControlDown()) {
			switch (e.getKeyCode()) {
			case KeyEvent.VK_A:
				selectAll();
				return;
			case KeyEvent.VK_C:
				copyToClipboard();
				return;
			case KeyEvent.VK_X:
				cutToClipboard();
				return;
			case KeyEvent.VK_V:
				pasteFromClipboard();
				return;
			case KeyEvent.VK_Z:
				if (e.isShiftDown()) {
					redo();
				} else {
					undo();
				}
				return;
			case KeyEvent.VK_Y:
				redo();
				return;
			}
		}
	}

	private void handleBackspace() {
		if (hasSelection()) {
			deleteSelection();
		} else if (cursor > 0 && !text.isEmpty()) {
			deleteCharBeforeCursor();
		}
	}

	private void deleteCharBeforeCursor() {
		StringBuilder sb = new StringBuilder(text);
		sb.deleteCharAt(cursor - 1);
		text = sb.toString();
		cursor--;
		cursor = Math.max(0, cursor);
		saveToHistory();
	}

	private void handleTextInput(char c) {
		if (legalCharacters.indexOf(c) != -1 && (maxLength == -1 || text.length() < maxLength)) {
			if (hasSelection()) {
				deleteSelection();
			}
			insertCharAtCursor(c);

		}
	}

	private void insertCharAtCursor(char c) {
		StringBuilder sb = new StringBuilder(text);
		sb.insert(cursor, c);
		text = sb.toString();
		cursor++;
		cursorBlink = true;
		cursorTimer = 0;
		saveToHistory();
	}

	private boolean hasSelection() {
		return selectionStart != -1 && selectionEnd != -1 && selectionStart != selectionEnd;
	}

	private void deleteSelection() {
		int start = Math.min(selectionStart, selectionEnd);
		int end = Math.max(selectionStart, selectionEnd);
		StringBuilder sb = new StringBuilder(text);
		sb.delete(start, end);
		text = sb.toString();
		cursor = start;
		clearSelection();
		saveToHistory();
	}

	private void updateCursorPosition(Vector2D mouse) {
		int relativeX = (int) (mouse.x - bounds.getX() - 3); // Account for padding
		Graphics2D g2d = (Graphics2D) graphicsPanel.getGraphics();
		g2d.setFont(font);

		if (text.isEmpty()) {
			cursor = 0;
			return;
		}

		for (int i = 0; i <= text.length(); i++) {
			int charWidth = g2d.getFontMetrics().stringWidth(text.substring(0, i));
			if (charWidth >= relativeX) {
				cursor = i;
				return;
			}
		}

		cursor = text.length();
	}

	private void clearSelection() {
		selectionStart = -1;
		selectionEnd = -1;
	}

	private void moveCursorLeft(boolean isShiftDown) {
		if (isShiftDown) {
			if (selectionStart == -1)
				selectionStart = cursor;
			cursor = Math.max(0, cursor - 1);
			selectionEnd = cursor;
		} else {
			cursor = Math.max(0, cursor - 1);
			clearSelection();
		}
	}

	private void moveCursorRight(boolean isShiftDown) {
		if (isShiftDown) {
			if (selectionStart == -1)
				selectionStart = cursor;
			cursor = Math.min(text.length(), cursor + 1);
			selectionEnd = cursor;
		} else {
			cursor = Math.min(text.length(), cursor + 1);
			clearSelection();
		}
	}

	public void keyReleased(KeyEvent e) {

	}

	@Override
	public Object getValue() {
		// TODO Auto-generated method stub
		return text;
	}

	@Override
	public void setValue(Object value) {
		text = value.toString();
		cursor = Math.min(cursor, text.length());
		clearSelection();
		saveToHistory();
	}

	private void copyToClipboard() {
		if (hasSelection()) {
			int start = Math.min(selectionStart, selectionEnd);
			int end = Math.max(selectionStart, selectionEnd);
			String selectedText = text.substring(start, end);
			
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			StringSelection stringSelection = new StringSelection(selectedText);
			clipboard.setContents(stringSelection, null);
		}
	}

	private void cutToClipboard() {
		if (hasSelection()) {
			copyToClipboard();
			deleteSelection();
		}
	}

	private void pasteFromClipboard() {
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
				String clipboardText = (String) clipboard.getData(DataFlavor.stringFlavor);
				
				// Filter the clipboard text to only include legal characters
				StringBuilder filteredText = new StringBuilder();
				for (char c : clipboardText.toCharArray()) {
					if (legalCharacters.indexOf(c) != -1) {
						filteredText.append(c);
					}
				}
				
				// Check if the resulting text would exceed max length
				String textToPaste = filteredText.toString();
				if (hasSelection()) {
					// Calculate the new text length after replacing selection
					int start = Math.min(selectionStart, selectionEnd);
					int end = Math.max(selectionStart, selectionEnd);
					int newLength = text.length() - (end - start) + textToPaste.length();
					if (maxLength != -1 && newLength > maxLength) {
						// Truncate the text to fit within max length
						int availableSpace = maxLength - (text.length() - (end - start));
						textToPaste = textToPaste.substring(0, Math.max(0, availableSpace));
					}
					deleteSelection();
				} else {
					// Check if adding the text would exceed max length
					if (maxLength != -1 && text.length() + textToPaste.length() > maxLength) {
						// Truncate the text to fit within max length
						int availableSpace = maxLength - text.length();
						textToPaste = textToPaste.substring(0, Math.max(0, availableSpace));
					}
				}
				
				// Insert the text at cursor position
				if (!textToPaste.isEmpty()) {
					StringBuilder sb = new StringBuilder(text);
					sb.insert(cursor, textToPaste);
					text = sb.toString();
					cursor += textToPaste.length();
					cursorBlink = true;
					cursorTimer = 0;
					saveToHistory();
				}
			}
		} catch (UnsupportedFlavorException | IOException e) {
			// Handle clipboard access errors silently
		}
	}

	private void saveToHistory() {
		// Remove any redo history when a new change is made
		if (undoIndex < undoHistory.size() - 1) {
			undoHistory.subList(undoIndex + 1, undoHistory.size()).clear();
		}
		
		// Add new state to history
		TextState newState = new TextState(text, cursor, selectionStart, selectionEnd);
		undoHistory.add(newState);
		undoIndex = undoHistory.size() - 1;
		
		// Limit history size
		if (undoHistory.size() > MAX_UNDO_HISTORY) {
			undoHistory.remove(0);
			undoIndex--;
		}
	}

	private void undo() {
		if (undoIndex > 0) {
			undoIndex--;
			restoreFromHistory();
		}
	}

	private void redo() {
		if (undoIndex < undoHistory.size() - 1) {
			undoIndex++;
			restoreFromHistory();
		}
	}

	private void restoreFromHistory() {
		if (undoIndex >= 0 && undoIndex < undoHistory.size()) {
			TextState state = undoHistory.get(undoIndex);
			text = state.text;
			cursor = state.cursor;
			selectionStart = state.selectionStart;
			selectionEnd = state.selectionEnd;
			cursorBlink = true;
			cursorTimer = 0;
		}
	}

}
