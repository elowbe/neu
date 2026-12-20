package com.jinteractive.gui.neo;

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

/**
 * Single-line number input with spinner controls, styled like CodeEditorDisplay.
 * One line only, no wrapping; character count is limited to columns.
 * Features: increment/decrement, Up/Down stepping, optional min/max/step,
 * integer or decimal mode, copy/paste, selection.
 */
public class NeoNumberInputDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;
	private static final BasicStroke STROKE = new BasicStroke(2);

	private static final Cursor TEXT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);
	private static final Cursor HAND_CURSOR = new Cursor(Cursor.HAND_CURSOR);

	private static final String LEGAL_CHARS = "0123456789eE.-";

	public String label;
	/** Column count; also the maximum number of characters allowed (one line, no wrap). */
	public int columns;
	public Font font;

	/** Maximum characters allowed; equals columns. One line only. */
	private int maxChars;

	private StringBuilder text = new StringBuilder("0");
	private int cursorPosition = 1;
	private int selectionStart = -1;
	private int selectionEnd = -1;

	private float cursorTimer;
	private boolean cursorBlink;

	private boolean isInteger;
	private Double min;
	private Double max;
	private double step = 1.0;

	private static final int SPINNER_WIDTH = 22;
	private static final int PADDING = 8;

	public NeoNumberInputDisplay(GraphicsPanel graphicsPanel, String label, int columns, Font font) {
		this(graphicsPanel, label, columns, font, false, null, null, 1.0);
	}

	public NeoNumberInputDisplay(GraphicsPanel graphicsPanel, String label, int columns, Font font,
			boolean integerMode, Double min, Double max, double step) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		this.font = font != null ? font : Fonts.FONT_SMALL;
		this.label = label;
		this.columns = Math.max(1, columns);
		this.maxChars = this.columns;
		this.isInteger = integerMode;
		this.min = min;
		this.max = max;
		this.step = step;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		focusable = true;
		/** For compatibility with Loom graph (e.g. dynamic sizing). */
		dynamic = true;
		contextMenu = new JPopupMenu();
		setupContextMenu();
	}

	protected JPopupMenu contextMenu;

	/** For compatibility with Loom graph; see InputDisplay.dynamic. */
	public boolean dynamic = true;

	@Override
	public void destroy() {
		graphicsPanel.removeKeyListener(this);
		graphicsPanel.removeMouseListener(this);
		super.destroy();
	}

	private void setupContextMenu() {
		JMenuItem copyItem = new JMenuItem("Copy");
		copyItem.addActionListener(e -> copy());
		contextMenu.add(copyItem);
		JMenuItem pasteItem = new JMenuItem("Paste");
		pasteItem.addActionListener(e -> paste());
		contextMenu.add(pasteItem);
		contextMenu.addSeparator();
		JMenuItem selectAllItem = new JMenuItem("Select All");
		selectAllItem.addActionListener(e -> selectAll());
		contextMenu.add(selectAllItem);
	}

	private boolean hasSelection() {
		return selectionStart >= 0 && selectionEnd >= 0 && (selectionStart != selectionEnd);
	}

	private int getSelStart() {
		return Math.min(selectionStart, selectionEnd);
	}

	private int getSelEnd() {
		return Math.max(selectionStart, selectionEnd);
	}

	private void clearSelection() {
		selectionStart = -1;
		selectionEnd = -1;
	}

	public void selectAll() {
		selectionStart = 0;
		selectionEnd = text.length();
		cursorPosition = text.length();
	}

	private void setSelectionStart() {
		selectionStart = cursorPosition;
		selectionEnd = cursorPosition;
	}

	private void setSelectionEnd() {
		selectionEnd = cursorPosition;
		if (selectionStart == selectionEnd) {
			clearSelection();
		}
	}

	private void deleteSelection() {
		if (!hasSelection()) return;
		int s = getSelStart();
		int e = getSelEnd();
		text.delete(s, e);
		cursorPosition = s;
		clearSelection();
	}

	private void insertAtCursor(String str) {
		if (hasSelection()) {
			deleteSelection();
		}
		// One line only: strip newlines and enforce char limit
		str = str.replace("\n", "").replace("\r", "");
		int space = maxChars - text.length();
		if (space <= 0) return;
		if (str.length() > space) {
			str = str.substring(0, space);
		}
		text.insert(cursorPosition, str);
		cursorPosition += str.length();
	}

	private boolean isLegalNumberChar(char c) {
		if (LEGAL_CHARS.indexOf(c) >= 0) return true;
		return false;
	}

	private boolean wouldBeValidNumber(String candidate) {
		if (candidate.isEmpty()) return true;
		try {
			double d = Double.parseDouble(candidate);
			if (min != null && d < min) return false;
			if (max != null && d > max) return false;
			return true;
		} catch (NumberFormatException e) {
			// Allow incomplete input like "-", ".", "1.", "1e", "1e-"
			String t = candidate.trim();
			if (t.isEmpty() || t.equals("-") || t.equals(".") || t.endsWith("e") || t.endsWith("E")
					|| t.endsWith("e-") || t.endsWith("E-") || t.endsWith("e+") || t.endsWith("E+")) {
				return true;
			}
			// Allow single minus at start or one dot
			int dotCount = 0;
			int minusCount = 0;
			for (int i = 0; i < t.length(); i++) {
				char c = t.charAt(i);
				if (c == '.') dotCount++;
				else if (c == '-') minusCount++;
			}
			if (dotCount <= 1 && minusCount <= 1 && (t.startsWith("-") || t.indexOf('-') < 0)) {
				return true;
			}
			return false;
		}
	}

	private void applyMinMax() {
		try {
			double d = Double.parseDouble(text.toString());
			if (min != null && d < min) {
				setTextValue(min);
			} else if (max != null && d > max) {
				setTextValue(max);
			}
		} catch (NumberFormatException ignored) {
		}
	}

	private void setTextValue(double value) {
		String s = isInteger ? String.valueOf((int) Math.round(value)) : String.valueOf(value);
		if (s.length() > maxChars) {
			s = s.substring(0, maxChars);
		}
		text = new StringBuilder(s);
		cursorPosition = text.length();
		clearSelection();
	}

	private void increment() {
		try {
			double v = Double.parseDouble(text.toString());
			v += step;
			if (max != null && v > max) v = max;
			setTextValue(v);
		} catch (NumberFormatException e) {
			setTextValue(min != null ? min : 0);
		}
	}

	private void decrement() {
		try {
			double v = Double.parseDouble(text.toString());
			v -= step;
			if (min != null && v < min) v = min;
			setTextValue(v);
		} catch (NumberFormatException e) {
			setTextValue(max != null ? max : 0);
		}
	}

	private boolean isInSpinnerUp(Vector2D mouse) {
		double rx = mouse.x - bounds.position.x;
		double ry = mouse.y - bounds.position.y;
		int w = (int) bounds.size.x;
		int h = (int) bounds.size.y;
		return rx >= w - SPINNER_WIDTH && rx < w && ry >= PADDING && ry < PADDING + (h - 2 * PADDING) / 2;
	}

	private boolean isInSpinnerDown(Vector2D mouse) {
		double rx = mouse.x - bounds.position.x;
		double ry = mouse.y - bounds.position.y;
		int w = (int) bounds.size.x;
		int h = (int) bounds.size.y;
		return rx >= w - SPINNER_WIDTH && rx < w && ry >= PADDING + (h - 2 * PADDING) / 2 && ry < h - PADDING;
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		Font activeFont = font != null ? font : Fonts.FONT_SMALL;
		g2d.setFont(activeFont);

		FontMetrics fm = g2d.getFontMetrics();
		int lineHeight = fm.getHeight();
		int maxWidth = columns * fm.charWidth('M');
		int height = NeoTheme.CONTROL_HEIGHT;
		int width = maxWidth + NeoTheme.PADDING * 2 + SPINNER_WIDTH;
		int textTop = (height - lineHeight) / 2;

		bounds.size.x = width;
		bounds.size.y = height;
		LabelBorder.apply(this, label);

		// Background
		if (isEnabled()) {
			boolean active = isFocused() || isHovered();
			g2d.setColor(isFocused() ? NeoTheme.PANEL_HOVER : NeoTheme.BACKGROUND);
			g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
			Stroke oldStroke = g2d.getStroke();
			g2d.setColor(active ? NeoTheme.ACCENT : NeoTheme.BORDER);
			g2d.setStroke(NeoTheme.BORDER_STROKE);
			g2d.drawRoundRect(1, 1, width - 2, height - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
			g2d.setStroke(oldStroke);
		} else {
			g2d.setColor(NeoTheme.PANEL);
			g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		}

		// Text area (exclude spinner)
		int textWidth = width - SPINNER_WIDTH - PADDING * 2;
		String visibleText = text.toString();

		// Selection background
		if (hasSelection()) {
			int s = getSelStart();
			int e = getSelEnd();
			String beforeSel = visibleText.substring(0, Math.min(s, visibleText.length()));
			String sel = visibleText.substring(Math.min(s, visibleText.length()), Math.min(e, visibleText.length()));
			int selX = NeoTheme.PADDING + fm.stringWidth(beforeSel);
			int selW = fm.stringWidth(sel);
			g2d.setColor(NeoTheme.SELECTION);
			g2d.fillRect(selX, textTop + 2, selW, lineHeight - 4);
		}

		// Text
		g2d.setColor(NeoTheme.TEXT);
		g2d.drawString(visibleText, NeoTheme.PADDING, textTop + fm.getAscent());

		// Cursor
		if (isFocused() && cursorBlink && !hasSelection()) {
			String beforeCursor = visibleText.substring(0, Math.min(cursorPosition, visibleText.length()));
			int cursorX = NeoTheme.PADDING + fm.stringWidth(beforeCursor);
			g2d.setColor(NeoTheme.ACCENT);
			g2d.fillRect(cursorX, textTop + 2, 2, lineHeight - 4);
		}

		// Spinner: divider and up/down arrows
		int sx = width - SPINNER_WIDTH;
		g2d.setColor(NeoTheme.BORDER);
		g2d.drawLine(sx, PADDING, sx, height - PADDING);
		int half = PADDING + (height - 2 * PADDING) / 2;
		g2d.drawLine(sx, half, width, half);

		g2d.setColor(isEnabled() ? NeoTheme.TEXT : NeoTheme.DIM);
		// Up arrow (triangle)
		int ax = sx + SPINNER_WIDTH / 2;
		int ayUp = PADDING + (half - PADDING) / 2;
		int triSize = 4;
		g2d.fillPolygon(
				new int[] { ax, ax - triSize, ax + triSize },
				new int[] { ayUp - triSize, ayUp + triSize, ayUp + triSize },
				3);
		// Down arrow
		int ayDown = half + (height - PADDING - half) / 2;
		g2d.fillPolygon(
				new int[] { ax, ax - triSize, ax + triSize },
				new int[] { ayDown + triSize, ayDown - triSize, ayDown - triSize },
				3);

		g2d.setFont(saveFont);
	}

	@Override
	public void think(Float delta) {
		cursorTimer += delta * 2;
		if (cursorTimer > 1) {
			cursorBlink = !cursorBlink;
			cursorTimer = 0;
		}
		if (isHovered() && isEnabled()) {
			Vector2D mouse = getCamera().getWorldMouse();
			hoverCursor = (isInSpinnerUp(mouse) || isInSpinnerDown(mouse)) ? HAND_CURSOR : TEXT_CURSOR;
		}
	}

	@Override
	public void onFocus() {
		cursorBlink = true;
		cursorTimer = 0;
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isEnabled()) return;
		if (button == ButtonType.LEFT && isHovered()) {
			if (isInSpinnerUp(mouse)) {
				increment();
				return;
			}
			if (isInSpinnerDown(mouse)) {
				decrement();
				return;
			}
			// Click in text area: set cursor position
			double rx = mouse.x - bounds.position.x;
			int textAreaWidth = (int) bounds.size.x - SPINNER_WIDTH - PADDING * 2;
			FontMetrics fm = graphicsPanel.getFontMetrics(font != null ? font : Fonts.FONT_SMALL);
			String s = text.toString();
			int best = 0;
			int x = (int) rx - NeoTheme.PADDING;
			for (int i = 0; i <= s.length(); i++) {
				int w = fm.stringWidth(s.substring(0, i));
				if (w <= x) best = i;
			}
			cursorPosition = best;
			clearSelection();
			cursorBlink = true;
			cursorTimer = 0;
		}
	}

	@Override
	public void mouseClicked(MouseEvent e) {
		if (e.getButton() == MouseEvent.BUTTON3 && isHovered() && isEnabled()) {
			contextMenu.show(graphicsPanel, e.getX(), e.getY());
		}
	}

	@Override
	public void mousePressed(MouseEvent e) {}

	@Override
	public void mouseReleased(MouseEvent e) {}

	@Override
	public void mouseEntered(MouseEvent e) {}

	@Override
	public void mouseExited(MouseEvent e) {}

	private void copy() {
		if (hasSelection()) {
			String sel = text.substring(getSelStart(), getSelEnd());
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(sel), null);
		}
	}

	private void paste() {
		try {
			Clipboard cb = Toolkit.getDefaultToolkit().getSystemClipboard();
			String s = (String) cb.getData(DataFlavor.stringFlavor);
			if (s != null) {
				StringBuilder filtered = new StringBuilder();
				for (int i = 0; i < s.length(); i++) {
					char c = s.charAt(i);
					if (c == '\n' || c == '\r') continue; // one line only
					if (isLegalNumberChar(c) || c == '+') {
						if (c == '+' && filtered.length() > 0) continue;
						filtered.append(c);
					}
				}
				insertAtCursor(filtered.toString()); // insertAtCursor enforces maxChars
				applyMinMax();
			}
		} catch (Exception ignored) {}
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isFocused() || !isEnabled()) return;

		boolean ctrl = Settings.isMac() ? e.isMetaDown() : e.isControlDown();

		switch (e.getKeyCode()) {
			case KeyEvent.VK_UP:
				increment();
				e.consume();
				return;
			case KeyEvent.VK_DOWN:
				decrement();
				e.consume();
				return;
			case KeyEvent.VK_LEFT:
				if (ctrl) {
					cursorPosition = 0;
					clearSelection();
				} else {
					if (cursorPosition > 0) cursorPosition--;
					if (!e.isShiftDown()) clearSelection();
					else setSelectionEnd();
				}
				cursorBlink = true;
				cursorTimer = 0;
				e.consume();
				return;
			case KeyEvent.VK_RIGHT:
				if (ctrl) {
					cursorPosition = text.length();
					clearSelection();
				} else {
					if (cursorPosition < text.length()) cursorPosition++;
					if (!e.isShiftDown()) clearSelection();
					else setSelectionEnd();
				}
				cursorBlink = true;
				cursorTimer = 0;
				e.consume();
				return;
			case KeyEvent.VK_HOME:
				if (!e.isShiftDown()) clearSelection();
				else setSelectionEnd();
				cursorPosition = 0;
				e.consume();
				return;
			case KeyEvent.VK_END:
				if (!e.isShiftDown()) clearSelection();
				else setSelectionEnd();
				cursorPosition = text.length();
				e.consume();
				return;
			case KeyEvent.VK_BACK_SPACE:
				if (hasSelection()) {
					deleteSelection();
				} else if (cursorPosition > 0) {
					text.deleteCharAt(cursorPosition - 1);
					cursorPosition--;
					applyMinMax();
				}
				cursorBlink = true;
				cursorTimer = 0;
				e.consume();
				return;
			case KeyEvent.VK_DELETE:
				if (hasSelection()) {
					deleteSelection();
				} else if (cursorPosition < text.length()) {
					text.deleteCharAt(cursorPosition);
					applyMinMax();
				}
				cursorBlink = true;
				cursorTimer = 0;
				e.consume();
				return;
			case KeyEvent.VK_A:
				if (ctrl) {
					selectAll();
					e.consume();
				}
				return;
			case KeyEvent.VK_C:
				if (ctrl) {
					copy();
					e.consume();
				}
				return;
			case KeyEvent.VK_V:
				if (ctrl) {
					paste();
					e.consume();
				}
				return;
			case KeyEvent.VK_X:
				if (ctrl) {
					copy();
					deleteSelection();
					e.consume();
				}
				return;
			default:
				break;
		}
	}

	@Override
	public void keyTyped(KeyEvent e) {
		if (!isFocused() || !isEnabled()) return;
		char c = e.getKeyChar();
		if (Character.isISOControl(c) && c != '\b') return;
		if (Settings.isMac() ? e.isMetaDown() : e.isControlDown()) return;

		if (isLegalNumberChar(c) || c == '+') {
			// Enforce char limit (one line)
			if (text.length() >= maxChars && !hasSelection()) return;
			String before = text.substring(0, cursorPosition);
			String after = text.substring(cursorPosition);
			String candidate = before + c + after;
			// Basic validation: one minus at start, one dot, e/E once
			if (c == '.' && text.toString().contains(".")) return;
			if (c == '-' && cursorPosition != 0) return;
			if ((c == 'e' || c == 'E') && (text.toString().toLowerCase().contains("e"))) return;
			if (c == '+' && cursorPosition != 0) return;
			if (!wouldBeValidNumber(candidate)) return;

			e.consume();
			insertAtCursor(String.valueOf(c));
			applyMinMax();
			cursorBlink = true;
			cursorTimer = 0;
		}
	}

	@Override
	public void keyReleased(KeyEvent e) {}

	@Override
	public Object getValue() {
		String s = text.toString().trim();
		if (s.isEmpty()) return isInteger ? 0 : 0.0;
		try {
			double d = Double.parseDouble(s);
			if (min != null && d < min) d = min;
			if (max != null && d > max) d = max;
			return isInteger ? (int) Math.round(d) : d;
		} catch (NumberFormatException e) {
			return isInteger ? 0 : 0.0;
		}
	}

	@Override
	public void setValue(Object value) {
		if (value == null) {
			text = new StringBuilder("0");
		} else if (value instanceof Number) {
			setTextValue(((Number) value).doubleValue());
		} else {
			String s = value.toString().trim().replace("\n", "").replace("\r", "");
			StringBuilder filtered = new StringBuilder();
			for (int i = 0; i < s.length() && filtered.length() < maxChars; i++) {
				char ch = s.charAt(i);
				if (LEGAL_CHARS.indexOf(ch) >= 0 || (ch == '+' && i == 0)) {
					filtered.append(ch);
				}
			}
			text = filtered.length() > 0 ? filtered : new StringBuilder("0");
			cursorPosition = text.length();
			clearSelection();
			applyMinMax();
		}
	}

	public void setIntegerMode(boolean integerMode) {
		this.isInteger = integerMode;
	}

	public void setRange(Double min, Double max) {
		this.min = min;
		this.max = max;
		applyMinMax();
	}

	public void setStep(double step) {
		this.step = step;
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub
		
	}
}
