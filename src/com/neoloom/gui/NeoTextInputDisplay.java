package com.neoloom.gui;

import java.awt.Rectangle;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.callbacks.TextInputCallback;
import com.neoloom.main.Neu;

public class NeoTextInputDisplay extends Display implements KeyListener {
	private static final long serialVersionUID = 1L;
	String displayText;
	public String text = "";
	String label;
	int columns;
	public TextInputCallback callback;
	private static final int PADDING = 10;
	int cursor;
	public String legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .:;',?![] {}\\|/><+=_-!@#~`$%^&*()\"  ";
	private int selectionStart = -1;
	private int selectionEnd = -1;
	private int maxLength = -1; // -1 means no limit
	private static Cursor textCursor = new Cursor(Cursor.TEXT_CURSOR);
	private boolean isDragging = false;

	public NeoTextInputDisplay(GraphicsPanel graphicsPanel, String label, int columns) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		font = Neu.font_small;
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
		int padding = PADDING;
		int width = g2d.getFontMetrics().stringWidth(displayText) + padding * 2;
		int height = 32;

		bounds.size.x = width;
		bounds.size.y = height;

		if (label != null && !label.isBlank()) {
			g2d.setFont(NeuUI.smallFont());
			g2d.setColor(NeuUI.MUTED);
			g2d.drawString(label, 2, -4);
			g2d.setFont(font);
		}
		Stroke oldStroke = g2d.getStroke();
		NeuUI.input(g2d, new Rectangle(0, 0, width, height), isFocused() ? 1f : 0f, false);
		g2d.setStroke(oldStroke);
		// Draw text with selection
		drawTextWithSelection(g2d, padding, height);

		// Draw cursor
		if (isFocused() && cursorBlink && (selectionStart == -1 || selectionStart == selectionEnd)) {
			cursor = Math.max(0, Math.min(cursor, text.length()));
			int cursorX = g2d.getFontMetrics().stringWidth(text.substring(0, cursor)) + padding;
			g2d.setColor(NeuUI.accent());
			g2d.fillRect(cursorX, 4, 2, height - 6);
		}

		g2d.setFont(saveFont);
	}

	private void drawTextWithSelection(Graphics2D g2d, int padding, int height) {
		Color textColor = isEnabled() ? NeuUI.TEXT : NeuUI.DIM;
		float baseline = NeuUI.baseline(g2d.getFontMetrics(), height / 2f);
		if (selectionStart == -1 || selectionStart == selectionEnd) {
			// No selection, draw all text normally
			g2d.setColor(textColor);
			g2d.drawString(displayText, padding, baseline);
		} else {
			int start = Math.min(selectionStart, selectionEnd);
			int end = Math.max(selectionStart, selectionEnd);

			// Draw non-selected text before selection
			g2d.setColor(textColor);
			String beforeSelection = text.substring(0, start);
			g2d.drawString(beforeSelection, padding, baseline);

			// Draw selected text
			String selectedText = text.substring(start, end);
			int selectedX = padding + g2d.getFontMetrics().stringWidth(beforeSelection);
			int selectedWidth = g2d.getFontMetrics().stringWidth(selectedText);
			NeuUI.textSelection(g2d, selectedX, 5, selectedWidth, height - 10);
			g2d.setColor(NeuUI.TEXT);
			g2d.drawString(selectedText, selectedX, baseline);

			// Draw non-selected text after selection
			g2d.setColor(textColor);
			String afterSelection = text.substring(end);
			int afterX = selectedX + selectedWidth;
			g2d.drawString(afterSelection, afterX, baseline);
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
		if (isControlDown(e) && e.getKeyCode() == KeyEvent.VK_A) {
			selectAll();
			return;
		}
	}
	private boolean isControlDown(KeyEvent e) {
		if(Settings.isMac()) {
			return e.isMetaDown();
		}else {
			return e.isControlDown();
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
		int relativeX = (int) (mouse.x - bounds.getX()) - PADDING;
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

}
