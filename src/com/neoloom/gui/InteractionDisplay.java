package com.neoloom.gui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

/**
 * Neu-rendered prompt and confirmation window.
 * <p>
 * The window chrome, text editor, selection, and controls are all drawn here so
 * these interactions do not fall back to the legacy dialog widgets.
 */
public final class InteractionDisplay extends Display implements KeyListener {
	private enum Mode {
		PROMPT, CONFIRMATION
	}

	public static final int WIDTH = 740;
	public static final int HEIGHT = 380;

	private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
	private static final int PADDING = 24;
	private static final int CONTENT_TOP = HEADER_HEIGHT + PADDING;
	private static final int CONTENT_BOTTOM = HEIGHT - FOOTER_HEIGHT - 22;
	private static final int BUTTON_HEIGHT = 32;

	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private static final Color ACCENT = Neu.neuColor;
	private static final Color SELECTION = ACCENT.darker().darker();
	private static final Cursor TEXT_FIELD_CURSOR = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR);

	private final Neu owner;
	private final Mode mode;
	private final String title;
	private final String message;
	private final int maximumLength;
	private final boolean allowCancel;
	private final Consumer<String> promptCallback;
	private final Consumer<Boolean> confirmationCallback;
	private final Runnable cancelCallback;

	private final Rectangle closeIconBounds = new Rectangle();
	private final Rectangle contentBounds = new Rectangle();
	private final Rectangle inputBounds = new Rectangle();
	private final Rectangle cancelBounds = new Rectangle();
	private final Rectangle secondaryBounds = new Rectangle();
	private final Rectangle primaryBounds = new Rectangle();

	private String value;
	private int caret;
	private int selectionStart = -1;
	private int selectionEnd = -1;
	private int visibleStart;
	private int dragAnchor;
	private boolean draggingSelection;
	private boolean caretVisible = true;
	private float caretTimer;
	private boolean showing;
	private boolean completed;

	public static InteractionDisplay prompt(Neu owner, String title, String message, String initialText,
			int maximumLength, Consumer<String> callback) {
		return new InteractionDisplay(owner, Mode.PROMPT, title, message, initialText, maximumLength, false,
				callback, null, null);
	}

	public static InteractionDisplay confirmation(Neu owner, String title, String message, boolean allowCancel,
			Consumer<Boolean> callback, Runnable cancelCallback) {
		return new InteractionDisplay(owner, Mode.CONFIRMATION, title, message, "", 0, allowCancel, null,
				callback, cancelCallback);
	}

	private InteractionDisplay(Neu owner, Mode mode, String title, String message, String initialText,
			int maximumLength, boolean allowCancel, Consumer<String> promptCallback,
			Consumer<Boolean> confirmationCallback, Runnable cancelCallback) {
		super(owner, owner.getCamera(4), new Box(0, 0, WIDTH, HEIGHT));
		this.owner = owner;
		this.mode = mode;
		this.title = title == null || title.isBlank()
				? mode == Mode.PROMPT ? "Prompt" : "Confirm"
				: title;
		this.message = message == null ? "" : message;
		this.maximumLength = maximumLength <= 0 ? Integer.MAX_VALUE : maximumLength;
		this.allowCancel = allowCancel;
		this.promptCallback = promptCallback;
		this.confirmationCallback = confirmationCallback;
		this.cancelCallback = cancelCallback;
		String proposedValue = initialText == null ? "" : singleLine(initialText);
		this.value = proposedValue.substring(0, Math.min(proposedValue.length(), this.maximumLength));
		this.caret = this.value.length();
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 2;
		owner.addKeyListener(this);
	}

	public void show() {
		showing = true;
		enabled = true;
		positionAtCenter();
		bringToFront();
		takeFocus();
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D graphics) {
		if (showing) {
			positionAtCenter();
		} else {
			bounds.position.x = -1_000_000;
			bounds.position.y = -1_000_000;
		}
		super.paint(graphics);
	}

	private void positionAtCenter() {
		bounds.position.x = -WIDTH / 2f;
		bounds.position.y = -HEIGHT / 2f;
	}

	@Override
	public void draw(Graphics2D target) {
		Graphics2D graphics = (Graphics2D) target.create();
		try {
			NeuUI.enterWindow(graphics, this, WIDTH, HEIGHT, motion.frame());
			NeuUI.shell(graphics, WIDTH, HEIGHT);
			graphics.clip(NeuUI.shellShape(WIDTH, HEIGHT));
			NeuUI.header(graphics, WIDTH, HEADER_HEIGHT, title, null, null, null);
			NeuUI.placeClose(closeIconBounds, WIDTH, HEADER_HEIGHT);
			NeuUI.closeButton(graphics, closeIconBounds, motion.hover("close", closeIconBounds.contains(localMouse())));
			contentBounds.setBounds(PADDING, CONTENT_TOP, WIDTH - PADDING * 2, CONTENT_BOTTOM - CONTENT_TOP);
			drawContent(graphics);
			drawFooter(graphics);
		} finally {
			graphics.dispose();
		}
	}

	private void drawContent(Graphics2D graphics) {
		if (mode == Mode.PROMPT) {
			drawPromptContent(graphics);
		} else {
			drawConfirmationContent(graphics);
		}
	}

	private void drawPromptContent(Graphics2D graphics) {
		graphics.setFont(Neu.font_small.deriveFont(14f));
		FontMetrics messageMetrics = graphics.getFontMetrics();
		List<String> lines = limitedWrappedLines(message, messageMetrics, contentBounds.width - 40, 3);
		graphics.setColor(TEXT);
		int baseline = contentBounds.y + 28;
		for (String line : lines) {
			graphics.drawString(line, contentBounds.x + 20, baseline);
			baseline += 20;
		}

		graphics.setFont(Neu.font_small_bold.deriveFont(12f));
		graphics.setColor(MUTED);
		graphics.drawString("RESPONSE", contentBounds.x + 20, contentBounds.y + 119);

		inputBounds.setBounds(contentBounds.x + 20, contentBounds.y + 130, contentBounds.width - 40, 46);
		drawInput(graphics);

		graphics.setFont(Neu.font_small.deriveFont(11f));
		graphics.setColor(DIM);
		String helper = maximumLength == Integer.MAX_VALUE ? "Enter to submit  •  Esc to cancel"
				: value.length() + " / " + maximumLength + "  •  Enter to submit  •  Esc to cancel";
		FontMetrics helperMetrics = graphics.getFontMetrics();
		graphics.drawString(helper, inputBounds.x + inputBounds.width - helperMetrics.stringWidth(helper),
				contentBounds.y + contentBounds.height - 10);
	}

	private void drawInput(Graphics2D graphics) {
		NeuUI.input(graphics, inputBounds, 1f, false);
		graphics.setFont(Neu.font_small.deriveFont(14f));
		FontMetrics metrics = graphics.getFontMetrics();
		int innerWidth = Math.max(1, inputBounds.width - 18);
		visibleStart = visibleStart(metrics, value, caret, innerWidth);
		int end = visibleEnd(metrics, value, visibleStart, innerWidth);
		String visible = value.substring(visibleStart, end);
		int textX = inputBounds.x + 9;
		int baseline = inputBounds.y
				+ (inputBounds.height + metrics.getAscent() - metrics.getDescent()) / 2;

		Shape oldClip = graphics.getClip();
		graphics.clipRect(inputBounds.x + 8, inputBounds.y + 2, innerWidth, inputBounds.height - 4);
		try {
			if (visible.isEmpty()) {
				graphics.setColor(DIM);
				graphics.drawString("Type a response", textX, baseline);
			} else {
				if (hasSelection()) {
					int low = Math.max(visibleStart, selectionLow());
					int high = Math.min(end, selectionHigh());
					if (low < high) {
						int selectionX = textX + metrics.stringWidth(value.substring(visibleStart, low));
						int selectionWidth = metrics.stringWidth(value.substring(low, high));
						graphics.setColor(SELECTION);
						graphics.fillRoundRect(selectionX, inputBounds.y + 6, selectionWidth,
								inputBounds.height - 12, 4, 4);
					}
				}
				graphics.setColor(TEXT);
				graphics.drawString(visible, textX, baseline);
			}
			if (caretVisible && !hasSelection()) {
				int caretX = textX + metrics.stringWidth(value.substring(visibleStart, Math.min(caret, end)));
				graphics.setColor(ACCENT);
				graphics.fillRect(caretX, inputBounds.y + 8, 1, inputBounds.height - 16);
			}
		} finally {
			graphics.setClip(oldClip);
		}
	}

	private void drawConfirmationContent(Graphics2D graphics) {
		graphics.setFont(Neu.font_small.deriveFont(15f));
		FontMetrics metrics = graphics.getFontMetrics();
		List<String> lines = limitedWrappedLines(message, metrics, contentBounds.width - 64, 7);
		int lineHeight = 22;
		int totalHeight = Math.max(lineHeight, lines.size() * lineHeight);
		int baseline = contentBounds.y + (contentBounds.height - totalHeight) / 2 + metrics.getAscent();
		graphics.setColor(TEXT);
		for (String line : lines) {
			int x = contentBounds.x + (contentBounds.width - metrics.stringWidth(line)) / 2;
			graphics.drawString(line, x, baseline);
			baseline += lineHeight;
		}
	}

	private void drawFooter(Graphics2D graphics) {
		int top = HEIGHT - FOOTER_HEIGHT;
		NeuUI.divider(graphics, 0, top, WIDTH);
		int buttonY = top + (FOOTER_HEIGHT - BUTTON_HEIGHT) / 2;

		primaryBounds.setBounds(WIDTH - PADDING - 92, buttonY, 92, BUTTON_HEIGHT);
		secondaryBounds.setBounds(primaryBounds.x - 102, buttonY, 92, BUTTON_HEIGHT);
		cancelBounds.setBounds(0, 0, 0, 0);

		if (mode == Mode.PROMPT) {
			drawButton(graphics, secondaryBounds, "Cancel", false);
			drawButton(graphics, primaryBounds, "OK", true);
			return;
		}

		if (allowCancel) {
			cancelBounds.setBounds(secondaryBounds.x - 102, buttonY, 92, BUTTON_HEIGHT);
			drawButton(graphics, cancelBounds, "Cancel", false);
		}
		drawButton(graphics, secondaryBounds, "No", false);
		drawButton(graphics, primaryBounds, "Yes", true);
	}

	private void drawButton(Graphics2D graphics, Rectangle buttonBounds, String label, boolean emphasized) {
		boolean hovered = buttonBounds.contains(localMouse());
		NeuUI.button(graphics, buttonBounds, label,
				emphasized ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.GHOST, motion.hover(label, hovered));
	}

	@Override
	public void think(Float delta) {
		caretTimer += delta * 2f;
		if (caretTimer > 1f) {
			caretTimer = 0f;
			caretVisible = !caretVisible;
		}
		if (mode == Mode.PROMPT && draggingSelection) {
			int target = caretAtX(localMouse().x);
			caret = target;
			selectionStart = dragAnchor;
			selectionEnd = target;
		}

		java.awt.Point mouse = localMouse();
		if (mode == Mode.PROMPT && inputBounds.contains(mouse)) {
			hoverCursor = TEXT_FIELD_CURSOR;
		} else if (closeIconBounds.contains(mouse) || primaryBounds.contains(mouse)
				|| secondaryBounds.contains(mouse) || cancelBounds.contains(mouse)) {
			hoverCursor = graphicsPanel.getHand();
		} else {
			hoverCursor = graphicsPanel.getDef();
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || (!isHovered() && !isFocused())) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (closeIconBounds.contains(local.x, local.y) || cancelBounds.contains(local.x, local.y)) {
			cancel();
			return;
		}
		if (primaryBounds.contains(local.x, local.y)) {
			if (mode == Mode.PROMPT) {
				submitPrompt();
			} else {
				choose(true);
			}
			return;
		}
		if (secondaryBounds.contains(local.x, local.y)) {
			if (mode == Mode.PROMPT) {
				cancel();
			} else {
				choose(false);
			}
			return;
		}
		if (mode == Mode.PROMPT && inputBounds.contains(local.x, local.y)) {
			takeFocus();
			caret = caretAtX((int) local.x);
			dragAnchor = caret;
			selectionStart = caret;
			selectionEnd = caret;
			draggingSelection = true;
			showCaret();
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			draggingSelection = false;
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (!isFocused()) {
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
			cancel();
			return;
		}
		if (mode == Mode.CONFIRMATION) {
			handleConfirmationKey(event);
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ENTER) {
			submitPrompt();
			return;
		}
		handleEditorKey(event);
	}

	private void handleConfirmationKey(KeyEvent event) {
		if (event.getKeyCode() == KeyEvent.VK_ENTER || event.getKeyCode() == KeyEvent.VK_Y) {
			choose(true);
		} else if (event.getKeyCode() == KeyEvent.VK_N) {
			choose(false);
		}
	}

	private void handleEditorKey(KeyEvent event) {
		boolean command = event.isControlDown() || event.isMetaDown();
		if (command && event.getKeyCode() == KeyEvent.VK_A) {
			selectionStart = 0;
			selectionEnd = value.length();
			caret = value.length();
			showCaret();
			return;
		}
		if (command && event.getKeyCode() == KeyEvent.VK_C) {
			copySelection(false);
			return;
		}
		if (command && event.getKeyCode() == KeyEvent.VK_X) {
			copySelection(true);
			return;
		}
		if (command && event.getKeyCode() == KeyEvent.VK_V) {
			replaceSelection(clipboardText());
			return;
		}

		switch (event.getKeyCode()) {
		case KeyEvent.VK_LEFT -> moveCaret(caret - 1, event.isShiftDown());
		case KeyEvent.VK_RIGHT -> moveCaret(caret + 1, event.isShiftDown());
		case KeyEvent.VK_HOME -> moveCaret(0, event.isShiftDown());
		case KeyEvent.VK_END -> moveCaret(value.length(), event.isShiftDown());
		case KeyEvent.VK_BACK_SPACE -> backspace();
		case KeyEvent.VK_DELETE -> deleteForward();
		default -> {
			char character = event.getKeyChar();
			if (!command && !Character.isISOControl(character)) {
				replaceSelection(String.valueOf(character));
			}
		}
		}
		showCaret();
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	private void submitPrompt() {
		if (completed) {
			return;
		}
		completed = true;
		try {
			if (promptCallback != null) {
				promptCallback.accept(value);
			}
		} finally {
			destroy();
		}
	}

	private void choose(boolean answer) {
		if (completed) {
			return;
		}
		completed = true;
		try {
			if (confirmationCallback != null) {
				confirmationCallback.accept(answer);
			}
		} finally {
			destroy();
		}
	}

	private void cancel() {
		if (completed) {
			return;
		}
		completed = true;
		try {
			if (cancelCallback != null) {
				cancelCallback.run();
			}
		} finally {
			destroy();
		}
	}

	private void moveCaret(int target, boolean selecting) {
		target = Math.max(0, Math.min(target, value.length()));
		if (selecting) {
			if (selectionStart < 0) {
				selectionStart = caret;
			}
			selectionEnd = target;
		} else {
			clearSelection();
		}
		caret = target;
	}

	private void backspace() {
		if (hasSelection()) {
			replaceSelection("");
		} else if (caret > 0) {
			value = value.substring(0, caret - 1) + value.substring(caret);
			caret--;
		}
	}

	private void deleteForward() {
		if (hasSelection()) {
			replaceSelection("");
		} else if (caret < value.length()) {
			value = value.substring(0, caret) + value.substring(caret + 1);
		}
	}

	private void replaceSelection(String replacement) {
		replacement = singleLine(replacement);
		int start = hasSelection() ? selectionLow() : caret;
		int end = hasSelection() ? selectionHigh() : caret;
		int available = maximumLength - (value.length() - (end - start));
		if (available <= 0) {
			replacement = "";
		} else if (replacement.length() > available) {
			replacement = replacement.substring(0, available);
		}
		value = value.substring(0, start) + replacement + value.substring(end);
		caret = start + replacement.length();
		clearSelection();
	}

	private boolean hasSelection() {
		return selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd;
	}

	private int selectionLow() {
		return Math.min(selectionStart, selectionEnd);
	}

	private int selectionHigh() {
		return Math.max(selectionStart, selectionEnd);
	}

	private void clearSelection() {
		selectionStart = -1;
		selectionEnd = -1;
	}

	private void copySelection(boolean cut) {
		if (!hasSelection()) {
			return;
		}
		String selected = value.substring(selectionLow(), selectionHigh());
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selected), null);
			if (cut) {
				replaceSelection("");
			}
		} catch (Exception ignored) {
		}
	}

	private static String clipboardText() {
		try {
			Object clipboardValue = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
			return clipboardValue == null ? "" : clipboardValue.toString();
		} catch (Exception ignored) {
			return "";
		}
	}

	private int caretAtX(int mouseX) {
		FontMetrics metrics = graphicsPanel.getFontMetrics(Neu.font_small.deriveFont(14f));
		int relative = mouseX - inputBounds.x - 9;
		int start = Math.max(0, Math.min(visibleStart, value.length()));
		if (relative <= 0) {
			return start;
		}
		int previousWidth = 0;
		for (int index = start + 1; index <= value.length(); index++) {
			int width = metrics.stringWidth(value.substring(start, index));
			if (relative < previousWidth + (width - previousWidth) / 2) {
				return index - 1;
			}
			if (relative <= width) {
				return index;
			}
			previousWidth = width;
		}
		return value.length();
	}

	private void showCaret() {
		caretVisible = true;
		caretTimer = 0f;
	}

	@Override
	public void destroy() {
		if (destroyed) {
			return;
		}
		showing = false;
		draggingSelection = false;
		owner.removeKeyListener(this);
		super.destroy();
	}

	private java.awt.Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new java.awt.Point((int) mouse.x, (int) mouse.y);
	}

	private static int visibleStart(FontMetrics metrics, String text, int caret, int width) {
		int start = 0;
		caret = Math.max(0, Math.min(caret, text.length()));
		while (start < caret && metrics.stringWidth(text.substring(start, caret)) > width) {
			start++;
		}
		return start;
	}

	private static int visibleEnd(FontMetrics metrics, String text, int start, int width) {
		int end = start;
		while (end < text.length() && metrics.stringWidth(text.substring(start, end + 1)) <= width) {
			end++;
		}
		return end;
	}

	private static String singleLine(String text) {
		return text == null ? "" : text.replace('\r', ' ').replace('\n', ' ');
	}

	private static List<String> limitedWrappedLines(String text, FontMetrics metrics, int maximumWidth,
			int maximumLines) {
		List<String> lines = wrapText(text, metrics, maximumWidth);
		if (lines.size() <= maximumLines) {
			return lines;
		}
		List<String> limited = new ArrayList<>(lines.subList(0, maximumLines));
		limited.set(maximumLines - 1, clipText(metrics, limited.get(maximumLines - 1) + "…", maximumWidth));
		return limited;
	}

	private static List<String> wrapText(String text, FontMetrics metrics, int maximumWidth) {
		List<String> lines = new ArrayList<>();
		String normalized = text == null ? "" : text.replace("\t", "    ");
		for (String paragraph : normalized.split("\\R", -1)) {
			if (paragraph.isEmpty()) {
				lines.add("");
				continue;
			}
			String remaining = paragraph;
			while (!remaining.isEmpty()) {
				if (metrics.stringWidth(remaining) <= maximumWidth) {
					lines.add(remaining);
					break;
				}
				int fit = largestFittingPrefix(remaining, metrics, maximumWidth);
				int breakAt = remaining.lastIndexOf(' ', fit);
				if (breakAt <= 0) {
					breakAt = fit;
				}
				lines.add(remaining.substring(0, breakAt).stripTrailing());
				remaining = remaining.substring(breakAt).stripLeading();
			}
		}
		if (lines.isEmpty()) {
			lines.add("");
		}
		return lines;
	}

	private static int largestFittingPrefix(String text, FontMetrics metrics, int maximumWidth) {
		int low = 1;
		int high = text.length();
		while (low < high) {
			int middle = (low + high + 1) / 2;
			if (metrics.stringWidth(text.substring(0, middle)) <= maximumWidth) {
				low = middle;
			} else {
				high = middle - 1;
			}
		}
		return Math.max(1, low);
	}

	private static String clipText(FontMetrics metrics, String text, int maximumWidth) {
		if (text == null || metrics.stringWidth(text) <= maximumWidth) {
			return text == null ? "" : text;
		}
		String ellipsis = "…";
		int end = text.length();
		while (end > 0 && metrics.stringWidth(text.substring(0, end) + ellipsis) > maximumWidth) {
			end--;
		}
		return text.substring(0, end) + ellipsis;
	}
}
