package com.neoloom.gui;

import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/** In-panel messages, choices, progress and short forms. No nested event loop. */
public final class NeuModal extends Display {
	private static final long serialVersionUID = 1L;
	private static final int LINE = 19;
	private final String title, message;
	private final String[] actions;
	private final Rectangle card = new Rectangle(), close = new Rectangle(), body = new Rectangle();
	private final List<Rectangle> buttons = new ArrayList<>();
	private final List<Field> fields = new ArrayList<>();
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private final Predicate<KeyEvent> keys = this::key;
	private final Display previous;
	private final Consumer<Integer> result;
	private ExportAction export;
	private File directory;
	private String error = "";
	private int active, scroll, maxScroll;
	private volatile float progress = -1;
	private volatile String progressText = "Starting download…";

	@FunctionalInterface
	public interface ExportAction {
		void write(File file, String query, String thinking) throws Exception;
	}

	public static void export(GraphicsPanel panel, File directory, String file, String query, String thinking,
			ExportAction write, Runnable done) {
		NeuModal modal = new NeuModal(panel, "Export Magic Hand Recording", directory.getAbsolutePath(),
				choice -> done.run(), "Export", "Cancel");
		modal.export = write;
		modal.directory = directory;
		modal.fields.add(new Field("File name", file, false));
		modal.fields.add(new Field("Trigger query", query, true));
		modal.fields.add(new Field("Thinking", thinking, true));
		modal.open();
	}

	public static void input(GraphicsPanel panel, String title, String message, String initial, boolean secret,
			Consumer<String> done) {
		Field value = new Field("", initial, false);
		value.secret = secret;
		NeuModal modal = new NeuModal(panel, title, message, choice -> done.accept(choice == 0 ? value.text : null),
				"OK", "Cancel");
		modal.fields.add(value);
		modal.open();
	}

	public static void choose(GraphicsPanel panel, String title, String message, Consumer<Integer> result,
			String... actions) {
		new NeuModal(panel, title, message, result, actions).open();
	}

	public static void message(GraphicsPanel panel, String title, String message) {
		choose(panel, title, message, choice -> {}, "OK");
	}

	public static NeuModal progress(GraphicsPanel panel, String title, String message) {
		NeuModal modal = new NeuModal(panel, title, message, choice -> {});
		modal.open();
		return modal;
	}

	public void updateProgress(float value, String label) {
		progress = value;
		progressText = label;
	}

	private NeuModal(GraphicsPanel panel, String title, String message, Consumer<Integer> result, String... actions) {
		super(panel, panel.getCamera(panel.cameras.size() - 1), new Box());
		this.title = title;
		this.message = message == null ? "" : message;
		this.actions = actions;
		this.result = result;
		previous = getFocused();
		elevation = Integer.MAX_VALUE;
		movable = false;
		for (int i = 0; i < actions.length; i++)
			buttons.add(new Rectangle());
	}

	private void open() {
		layout();
		bringToFront();
		takeFocus();
		graphicsPanel.addKeyInterceptor(keys);
	}

	@Override
	public void destroy() {
		if (isDestroyed())
			return;
		graphicsPanel.removeKeyInterceptor(keys);
		boolean restore = isFocused();
		super.destroy();
		if (restore && previous != null && !previous.isDestroyed() && previous.isEnabled())
			previous.takeFocus();
	}

	private synchronized void finish(int choice) {
		if (isDestroyed() || actions.length == 0)
			return;
		if (choice == 0 && export != null) {
			String leaf = new File(fields.get(0).text.trim()).getName();
			if (leaf.isBlank() || leaf.equals(".") || leaf.equals("..")) {
				error = "Enter a valid file name.";
				active = 0;
				return;
			}
			if (!leaf.toLowerCase(Locale.ROOT).endsWith(".json"))
				leaf += ".json";
			try {
				export.write(new File(directory, leaf), fields.get(1).text, fields.get(2).text);
			} catch (Exception e) {
				error = "Could not write file. " + e.getMessage();
				return;
			}
		}
		destroy();
		result.accept(choice);
	}

	private void layout() {
		Vector2D tl = getCamera().screenToWorld(new Vector2D(0, 0)).clone();
		Vector2D br = getCamera().screenToWorld(new Vector2D(graphicsPanel.getWidth(), graphicsPanel.getHeight()));
		bounds.position.set(tl.x, tl.y);
		bounds.size.set(br.x - tl.x, br.y - tl.y);
		int w = Math.min(680, Math.max(380, bounds.getWidth() - 32));
		int h = Math.min(Math.max(320, bounds.getHeight() - 32),
				export != null ? 550 : actions.length == 0 ? 180 : message.length() > 360 ? 450 : 254);
		card.setBounds((bounds.getWidth() - w) / 2, (bounds.getHeight() - h) / 2, w, h);
	}

	@Override public boolean onScreen() { return true; }
	@Override public void paint(Graphics2D g) { layout(); super.paint(g); }
	@Override public void think(Float delta) {}
	@Override public void onFocus() {}
	@Override public void onMouseUp(Vector2D mouse, ButtonType button) {}

	private java.awt.Point local(Vector2D mouse) {
		return new java.awt.Point(Math.round(mouse.x - bounds.position.x) - card.x,
				Math.round(mouse.y - bounds.position.y) - card.y);
	}

	@Override
	public synchronized void draw(Graphics2D target) {
		Graphics2D g = (Graphics2D) target.create();
		try {
			NeuUI.hints(g);
			NeuUI.scrim(g, this, motion.frame());
			g.translate(card.x, card.y);
			int w = card.width, h = card.height;
			NeuUI.shell(g, w, h);
			NeuUI.header(g, w, NeuUI.HEADER_HEIGHT, title, null, null, null);
			java.awt.Point mouse = local(getCamera().getWorldMouse());
			if (actions.length > 0) {
				NeuUI.placeClose(close, w, NeuUI.HEADER_HEIGHT);
				NeuUI.closeButton(g, close, motion.hover("close", close.contains(mouse)));
			}
			int footer = h - NeuUI.FOOTER_HEIGHT;
			g.setFont(NeuUI.bodyFont());
			body.setBounds(22, NeuUI.HEADER_HEIGHT + 16, w - 44, footer - NeuUI.HEADER_HEIGHT - 32);
			if (export != null) {
				g.setColor(error.isEmpty() ? NeuUI.MUTED : NeuUI.DANGER);
				g.drawString(NeuUI.fit(g.getFontMetrics(), error.isEmpty() ? message : error, body.width), 22, body.y + 13);
				int y = body.y + 22;
				int lines = (body.height - 22 - 58) / 2;
				for (int i = 0; i < fields.size(); i++) {
					int height = i == 0 ? 58 : lines;
					fields.get(i).draw(g, y, body.width, height, i == active);
					y += height;
				}
			} else if (actions.length == 0) {
				g.setColor(NeuUI.TEXT);
				g.drawString(message, 22, body.y + 14);
				NeuUI.progress(g, new Rectangle(22, body.y + 36, body.width, 6), progress, NeuUI.accent());
				g.setColor(NeuUI.MUTED);
				g.drawString(progressText, 22, body.y + 70);
				return;
			} else {
				if (!fields.isEmpty()) {
					body.height -= 60;
					fields.get(0).draw(g, footer - 70, body.width, 58, true);
				}
				List<Integer> starts = wrap(message, g.getFontMetrics(), body.width - 10);
				maxScroll = Math.max(0, starts.size() * LINE - body.height);
				scroll = Math.min(scroll, maxScroll);
				Shape clip = g.getClip();
				g.clip(body);
				g.setColor(NeuUI.TEXT);
				for (int i = 0; i < starts.size(); i++)
					g.drawString(line(message, starts, i), body.x, body.y + 14 + i * LINE - scroll);
				g.setClip(clip);
				NeuUI.scrollThumb(g, w - 12, body.y, body.height, starts.size() * LINE, scroll);
			}
			NeuUI.divider(g, 0, footer, w);
			int x = w - 20;
			for (int i = 0; i < actions.length; i++) {
				Rectangle r = buttons.get(i);
				int width = Math.min((w - 40 - 8 * (actions.length - 1)) / actions.length,
						Math.max(84, g.getFontMetrics(NeuUI.buttonFont()).stringWidth(actions[i]) + 24));
				r.setBounds(x - width, footer + 11, width, 32);
				NeuUI.button(g, r, actions[i], i == 0 ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.GHOST,
						motion.hover(actions[i], r.contains(mouse)));
				x = r.x - 8;
			}
		} finally {
			g.dispose();
		}
	}

	@Override
	public synchronized void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !isHovered())
			return;
		java.awt.Point point = local(mouse);
		if (close.contains(point)) {
			finish(-1);
			return;
		}
		for (int i = 0; i < buttons.size(); i++)
			if (buttons.get(i).contains(point)) {
				finish(i);
				return;
			}
		for (int i = 0; i < fields.size(); i++)
			if (fields.get(i).box.contains(point)) {
				active = i;
				fields.get(i).click(point);
			}
	}

	@Override
	public synchronized void onScroll(Vector2D mouse, int amount) {
		for (Field field : fields)
			if (field.multi && field.box.contains(local(mouse))) {
				field.first = Math.max(0, Math.min(field.maxFirst, field.first - amount));
				return;
			}
		scroll = Math.max(0, Math.min(maxScroll, scroll - amount * LINE * 2));
	}

	private synchronized boolean key(KeyEvent e) {
		Display focused = getFocused();
		if (isDestroyed() || (focused != null && focused != this && focused.elevation >= elevation)
				|| focused instanceof com.jinteractive.gui.neo.NeoFileExplorerDisplay)
			return false;
		if (e.getID() == KeyEvent.KEY_PRESSED) {
			switch (e.getKeyCode()) {
			case KeyEvent.VK_ESCAPE -> finish(-1);
			case KeyEvent.VK_ENTER -> {
				if (!fields.isEmpty() && fields.get(active).multi && !e.isMetaDown() && !e.isControlDown())
					fields.get(active).replace("\n");
				else
					finish(0);
			}
			case KeyEvent.VK_TAB -> {
				if (!fields.isEmpty())
					active = Math.floorMod(active + (e.isShiftDown() ? -1 : 1), fields.size());
			}
			default -> {
				if (!fields.isEmpty())
					fields.get(active).key(e);
				else if (e.getKeyCode() == KeyEvent.VK_DOWN || e.getKeyCode() == KeyEvent.VK_UP)
					onScroll(getCamera().getWorldMouse(), e.getKeyCode() == KeyEvent.VK_UP ? 1 : -1);
			}
			}
		} else if (!fields.isEmpty() && e.getID() == KeyEvent.KEY_TYPED && !e.isControlDown() && !e.isMetaDown()
				&& !Character.isISOControl(e.getKeyChar()) && e.getKeyChar() != KeyEvent.CHAR_UNDEFINED) {
			fields.get(active).replace(String.valueOf(e.getKeyChar()));
		}
		return true;
	}

	// Keep offsets into the original string so soft wrapping never changes exported text.
	private static List<Integer> wrap(String text, FontMetrics fm, int width) {
		List<Integer> starts = new ArrayList<>();
		starts.add(0);
		int x = 0, space = -1;
		for (int i = 0; i < text.length(); i++) {
			char ch = text.charAt(i);
			if (ch == '\n') {
				starts.add(i + 1);
				x = 0;
				space = -1;
			} else if ((x += fm.charWidth(ch)) > width && i > starts.get(starts.size() - 1)) {
				int next = space < 0 ? i : space + 1;
				starts.add(next);
				i = next - 1;
				x = 0;
				space = -1;
			} else if (ch == ' ')
				space = i;
		}
		return starts;
	}

	private static String line(String text, List<Integer> starts, int row) {
		return text.substring(starts.get(row), row + 1 == starts.size() ? text.length() : starts.get(row + 1))
				.replace("\n", "");
	}

	static final class Field {
		final String label;
		final boolean multi;
		final Rectangle box = new Rectangle();
		String text;
		int caret, anchor, first, maxFirst, offset;
		boolean reveal = true, secret;
		List<Integer> starts = List.of(0);
		FontMetrics fm, wrappedFont;
		int wrappedWidth;

		Field(String label, String text, boolean multi) {
			this.label = label;
			this.text = text == null ? "" : text;
			this.multi = multi;
			caret = anchor = multi ? 0 : this.text.length();
		}

		int row() {
			int i = 0;
			while (i + 1 < starts.size() && starts.get(i + 1) <= caret)
				i++;
			return i;
		}

		void draw(Graphics2D g, int y, int width, int height, boolean focused) {
			g.setColor(NeuUI.MUTED);
			g.setFont(NeuUI.smallFont());
			g.drawString(label, 22, y + 13);
			box.setBounds(22, y + 18, width, height - 24);
			NeuUI.input(g, box, focused ? 1f : 0f, false);
			g.setFont(NeuUI.bodyFont());
			fm = g.getFontMetrics();
			if (multi && (wrappedWidth != width || wrappedFont != fm)) {
				wrappedWidth = width;
				wrappedFont = fm;
				starts = wrap(text, fm, width - 26);
			}
			int row = row(), count = Math.max(1, (box.height - 10) / LINE);
			maxFirst = Math.max(0, starts.size() - count);
			String shown = secret ? "•".repeat(text.length()) : text;
			int cx = fm.stringWidth(shown.substring(starts.get(row), caret));
			if (reveal) {
				first = Math.min(row, Math.max(first, row - count + 1));
				offset = multi ? 0 : Math.min(cx, Math.max(offset, cx - width + 24));
				reveal = false;
			}
			first = Math.min(first, maxFirst);
			Shape clip = g.getClip();
			g.clipRect(box.x + 8, box.y, width - 16, box.height);
			int x = box.x + 10 - offset;
			for (int i = first; i < Math.min(first + count, starts.size()); i++) {
				int top = box.y + 6 + (i - first) * LINE;
				String value = line(shown, starts, i);
				int lo = Math.max(0, Math.min(anchor, caret) - starts.get(i));
				int hi = Math.min(value.length(), Math.max(anchor, caret) - starts.get(i));
				if (focused && hi > lo)
					NeuUI.textSelection(g, x + fm.stringWidth(value.substring(0, lo)), top,
							fm.stringWidth(value.substring(lo, hi)), LINE);
				g.setColor(NeuUI.TEXT);
				g.drawString(value, x, top + 14);
				if (focused && i == row) {
					g.setColor(NeuUI.accent());
					g.fillRect(x + cx, top, 1, LINE);
				}
			}
			g.setClip(clip);
			NeuUI.scrollThumb(g, box.x + width - 7, box.y + 6, count * LINE, starts.size() * LINE, first * LINE);
		}

		void click(java.awt.Point p) {
			int i = Math.max(0, Math.min(starts.size() - 1, first + (p.y - box.y - 6) / LINE));
			int x = p.x - box.x - 10 + offset;
			String value = line(secret ? "•".repeat(text.length()) : text, starts, i);
			int col = 0;
			while (col < value.length() && x > fm.charWidth(value.charAt(col)) / 2)
				x -= fm.charWidth(value.charAt(col++));
			caret = anchor = starts.get(i) + col;
		}

		void replace(String value) {
			if (!multi)
				value = value.replace("\n", "").replace("\r", "");
			int start = Math.min(anchor, caret);
			text = text.substring(0, start) + value + text.substring(Math.max(anchor, caret));
			anchor = caret = start + value.length();
			reveal = true;
			if (fm != null && multi)
				starts = wrap(text, fm, box.width - 26);
		}

		void key(KeyEvent e) {
			int code = e.getKeyCode();
			if (e.isMetaDown() || e.isControlDown()) {
				try {
					var clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
					if (code == KeyEvent.VK_A) {
						anchor = 0;
						caret = text.length();
					} else if (code == KeyEvent.VK_V)
						replace((String) clipboard.getData(DataFlavor.stringFlavor));
					else if (!secret && (code == KeyEvent.VK_C || code == KeyEvent.VK_X) && caret != anchor) {
						clipboard.setContents(new StringSelection(text.substring(Math.min(anchor, caret), Math.max(anchor, caret))), null);
						if (code == KeyEvent.VK_X)
							replace("");
					}
				} catch (Exception unavailable) {
					Toolkit.getDefaultToolkit().beep();
				}
			} else {
				int row = row(), col = caret - starts.get(row);
				switch (code) {
				case KeyEvent.VK_BACK_SPACE, KeyEvent.VK_DELETE -> {
					if (anchor == caret)
						anchor = Math.clamp(caret + (code == KeyEvent.VK_DELETE ? 1 : -1), 0, text.length());
					replace("");
				}
				case KeyEvent.VK_LEFT -> caret = Math.max(0, caret - 1);
				case KeyEvent.VK_RIGHT -> caret = Math.min(text.length(), caret + 1);
				case KeyEvent.VK_HOME -> caret = starts.get(row);
				case KeyEvent.VK_END -> caret = starts.get(row) + line(text, starts, row).length();
				case KeyEvent.VK_UP, KeyEvent.VK_DOWN -> {
					int next = Math.clamp(row + (code == KeyEvent.VK_UP ? -1 : 1), 0, starts.size() - 1);
					caret = starts.get(next) + Math.min(col, line(text, starts, next).length());
				}
				default -> { return; }
				}
				if (!e.isShiftDown())
					anchor = caret;
			}
			reveal = true;
		}
	}
}
