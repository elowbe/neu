package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.TextInputCallback;

public class NeoInputDisplay extends Display implements KeyListener, ValuableDisplay {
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

	public NeoInputDisplay(Camera camera, Font font, String label, int columns) {
		super(camera.graphicsPanel, camera, new Box(0, 0, 1, 1));
		this.font = font;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		this.label = label;
		this.columns = columns;
		this.displayText = createSpaces(columns);
		focusable = true;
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
	}

	@Override
	public void draw(Graphics2D g2d) {
		displayText = padRight(text, columns);
		Font saveFont = g2d.getFont();
		g2d.setFont(font);
		int padding = 3;

		// Calculate text dimensions
		FontMetrics fm = g2d.getFontMetrics();
		int textWidth = fm.stringWidth(displayText) + padding * 2;
		int textHeight = fm.getHeight();

		// Calculate label dimensions
		int labelHeight = 0;
		int labelWidth = 0;
		if (label != null && !label.trim().isEmpty()) {
			String labelText = " " + label + " ";
			labelWidth = fm.stringWidth(labelText);
			labelHeight = textHeight - 3; // Added padding
		}

		// Set bounds to accommodate both label and text field
		bounds.size.x = Math.max(textWidth, labelWidth);
		bounds.size.y = textHeight + labelHeight;

		// Draw label if present
		if (label != null && !label.trim().isEmpty()) {
			String labelText = " " + label + " ";
			g2d.setColor(Colors.white);
			g2d.fillRoundRect(0, 0, labelWidth, textHeight + 5, 12, 12);
			g2d.drawRect(0, 10, labelWidth, textHeight + 5);
			g2d.drawRoundRect(0, 0, labelWidth, textHeight + 5, 12, 12);
			g2d.setColor(Colors.black);
			g2d.drawString(labelText, 0, textHeight - 8);

			// Translate for text field drawing
			g2d.translate(0, labelHeight);
		}

		// Draw text field background
		if (isEnabled()) {
			g2d.setColor(isHovered() || isFocused() ? Colors.white : Colors.black);
			g2d.fillRoundRect(0, 0, textWidth, textHeight, 12, 12);

			// Draw border
			Stroke oldStroke = g2d.getStroke();
			g2d.setColor(Colors.white);
			g2d.setStroke(stroke);
			g2d.drawRoundRect(0, 0, textWidth, textHeight, 12, 12);
			g2d.setStroke(oldStroke);
		}

		if (!isEnabled()) {
			g2d.setColor(Colors.white);
		}

		// Draw text with selection
		drawTextWithSelection(g2d, padding, textHeight);

		// Draw cursor
		if (isFocused() && cursorBlink && (selectionStart == -1 || selectionStart == selectionEnd)) {
			cursor = Math.max(0, Math.min(cursor, text.length()));
			int cursorX = fm.stringWidth(text.substring(0, cursor)) + padding;
			g2d.setColor(Colors.gray);
			g2d.fillRect(cursorX, 4, 2, textHeight - 6);
		}

		// Restore original transformation if label was drawn
		if (label != null && !label.trim().isEmpty()) {
			g2d.translate(0, -labelHeight);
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
		if (e.isControlDown() && e.getKeyCode() == KeyEvent.VK_A) {
			selectAll();
			return;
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
	}

	private void updateCursorPosition(Vector2D mouse) {
		int relativeX = (int) (mouse.x - bounds.getX());
		Graphics2D g2d = (Graphics2D) graphicsPanel.getGraphics();
		g2d.setFont(font);

		for (int i = 0; i <= text.length(); i++) {
			int charWidth = g2d.getFontMetrics().stringWidth(text.substring(0, i));
			if (charWidth >= relativeX) {
				cursor = i;
				break;
			}
		}

		if (relativeX > g2d.getFontMetrics().stringWidth(text)) {
			cursor = text.length();
		}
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
		return text;
	}

	@Override
	public void setValue(Object value) {
		text = value.toString();

	}

}
