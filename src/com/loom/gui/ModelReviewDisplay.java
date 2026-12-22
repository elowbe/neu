package com.loom.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.NeoTheme;
import com.jinteractive.gui.neo.NeoWindowChrome;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.modelmodules.ModelTrust.Decision;

/** Shared with exported graph apps, whose runtime does not contain the Neu editor. */
public final class ModelReviewDisplay extends Display {
	private static final long serialVersionUID = 1L;
	private static final Font CODE = new Font(Font.MONOSPACED, Font.PLAIN, 13);
	private static final int LINE = 19;
	private final String name, details;
	private final Consumer<Decision> done;
	private final EnumMap<Decision, Rectangle> modes = new EnumMap<>(Decision.class);
	private final String reviewer, buildAction;
	private final Path project;
	private final boolean escalated;
	private final Display previous;
	private final Predicate<KeyEvent> keys = this::key;
	private final Rectangle card = new Rectangle(), close = new Rectangle(), cancel = new Rectangle(),
			approve = new Rectangle(), body = new Rectangle();
	private final List<String> lines = new ArrayList<>();
	private int first, page, width;
	private Decision selected = Decision.ONCE, accepted = Decision.CANCEL;

	public ModelReviewDisplay(GraphicsPanel panel, String name, String details, Path project, String reviewer,
			String reason, boolean rememberTrust, Consumer<Decision> done) {
		this(panel, name, details, project, reviewer, reason, rememberTrust, done, null);
	}

	public ModelReviewDisplay(GraphicsPanel panel, String name, String details, Path project, String reviewer,
			String reason, boolean rememberTrust, Consumer<Decision> done, String buildAction) {
		super(panel, panel.getCamera(panel.cameras.size() - 1), new Box());
		previous = getFocused();
		this.name = name;
		this.buildAction = buildAction;
		this.project = project;
		this.reviewer = reviewer;
		this.escalated = reason != null;
		this.details = (escalated ? "Manual review\n" + reason + "\n\n" : "")
				+ (project == null ? "" : "Project: " + project + "\n") + details;
		modes.put(Decision.ONCE, new Rectangle());
		if (rememberTrust) modes.put(Decision.SESSION, new Rectangle());
		if (rememberTrust && project != null) modes.put(Decision.PROJECT, new Rectangle());
		if (reviewer != null && !escalated) modes.put(Decision.AGENT, new Rectangle());
		this.done = done;
		movable = false;
		elevation = Integer.MAX_VALUE;
		layout();
		takeFocus();
		panel.addKeyInterceptor(keys);
	}

	@Override public synchronized void destroy() {
		if (isDestroyed()) return;
		graphicsPanel.removeKeyInterceptor(keys);
		boolean restore = isFocused();
		super.destroy();
		if (restore && previous != null && previous.isEnabled() && !previous.isDestroyed()) previous.takeFocus();
		done.accept(accepted);
	}

	private void layout() {
		Vector2D tl = getCamera().screenToWorld(new Vector2D()).clone();
		Vector2D br = getCamera().screenToWorld(new Vector2D(graphicsPanel.getWidth(), graphicsPanel.getHeight()));
		bounds.position.set(tl.x, tl.y);
		bounds.size.set(br.x - tl.x, br.y - tl.y);
		int w = Math.min(860, bounds.getWidth() - 20), h = Math.min(700, bounds.getHeight() - 20);
		card.setBounds((bounds.getWidth() - w) / 2, (bounds.getHeight() - h) / 2, w, h);
		close.setBounds(w - 44, 9, 28, 28);
		int gap = w < 260 ? 5 : 18;
		approve.setBounds(w - gap - 130, h - 43, 130, 32);
		if (w >= 210) cancel.setBounds(approve.x - 76 - gap, approve.y, 76, 32);
		else cancel.setBounds(0, 0, 0, 0);
		int top = w < 400 || h < 325 ? 75 : 100;
		int extra = h < 260 || w < 276 ? 0 : w < 580 ? 104 : 86;
		int step = (w - 30) / modes.size(), i = 0;
		for (Rectangle option : modes.values()) {
			if (extra == 0) option.setBounds(0, 0, 0, 0);
			else option.setBounds(18 + i++ * step, h - extra - 50, step - 6, 30);
		}
		if (extra == 0) selected = Decision.ONCE;
		body.setBounds(18, top, w - 36, h - top - 60 - extra);
		page = Math.max(1, body.height / LINE);
	}

	private void wrap(FontMetrics fm) {
		if (width == body.width) { scroll(0); return; }
		width = body.width;
		lines.clear();
		int columns = Math.max(1, (width - 12) / Math.max(1, fm.charWidth('M')));
		for (String line : details.replace("\t", "    ").split("\n", -1)) {
			for (int i = 0; i < Math.max(1, line.length()); i += columns)
				lines.add(line.substring(i, Math.min(i + columns, line.length())));
		}
		scroll(0);
	}

	@Override public boolean onScreen() { return true; }
	@Override public void paint(Graphics2D g) { layout(); super.paint(g); }
	@Override public void think(Float delta) {}
	@Override public void onFocus() {}
	@Override public void onMouseUp(Vector2D mouse, ButtonType button) {}

	private Point local(Vector2D mouse) {
		return new Point(Math.round(mouse.x - bounds.position.x) - card.x,
				Math.round(mouse.y - bounds.position.y) - card.y);
	}

	@Override public synchronized void draw(Graphics2D target) {
		Graphics2D g = (Graphics2D) target.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setColor(new Color(0, 0, 0, 165));
			g.fillRect(0, 0, bounds.getWidth(), bounds.getHeight());
			g.translate(card.x, card.y);
			g.setColor(NeoTheme.BACKGROUND);
			g.fillRoundRect(0, 0, card.width, card.height, NeoWindowChrome.ARC, NeoWindowChrome.ARC);
			g.setColor(NeoWindowChrome.HAIRLINE);
			g.drawRoundRect(0, 0, card.width, card.height, NeoWindowChrome.ARC, NeoWindowChrome.ARC);
			NeoWindowChrome.header(g, card.width, NeoWindowChrome.HEADER, 52, "Review model", name, null,
					NeoTheme.ACCENT, CODE);
			Point mouse = local(getCamera().getWorldMouse());
			NeoWindowChrome.control(g, close, close.contains(mouse) ? 1 : 0, true);
			g.setFont(CODE);
			g.setColor(new Color(0xFFB547));
			if (body.y == 75) {
				g.drawString("Runs as you", 18, 64);
			} else {
				g.drawString("Python runs with your account’s permissions.", 18, 68);
				g.drawString(escalated ? "Your approval is required." : "Only run code and downloads you trust.", 18, 86);
			}
			wrap(g.getFontMetrics());
			g.setColor(NeoWindowChrome.TEXT);
			for (int i = first; i < Math.min(lines.size(), first + page); i++)
				g.drawString(lines.get(i), body.x, body.y + 14 + (i - first) * LINE);
			if (lines.size() > page) {
				int thumb = Math.max(18, body.height * page / lines.size());
				g.setColor(NeoWindowChrome.MUTED);
				g.fillRoundRect(card.width - 12, body.y + (body.height - thumb) * first / (lines.size() - page),
						4, thumb, 4, 4);
			}
			g.setColor(NeoWindowChrome.DIVIDER);
			g.fillRect(0, card.height - NeoWindowChrome.FOOTER, card.width, 1);
			for (var mode : modes.entrySet()) {
				Rectangle box = mode.getValue();
				if (box.isEmpty()) continue;
				String label = switch (mode.getKey()) {
				case SESSION -> "Session";
				case PROJECT -> "Project";
				case AGENT -> box.width < 110 ? "Agent" : "Agent review";
				default -> buildAction == null ? "Once" : "Build";
				};
				button(g, mouse, box, label);
				if (selected == mode.getKey()) {
					g.setColor(NeoTheme.ACCENT);
					g.drawRoundRect(box.x, box.y, box.width, box.height, NeoTheme.RADIUS, NeoTheme.RADIUS);
				}
			}
			hint(g);
			if (!cancel.isEmpty()) button(g, mouse, cancel, "Cancel");
			button(g, mouse, approve, switch (selected) {
			case SESSION -> "Trust session";
			case PROJECT -> "Trust project";
			case AGENT -> "Scan and run";
			default -> buildAction == null ? "Trust once" : buildAction;
			});
		} finally { g.dispose(); }
	}

	private void hint(Graphics2D g) {
		Rectangle first = modes.get(Decision.ONCE);
		if (first.isEmpty()) return;
		String text = switch (selected) {
		case SESSION -> "Trust code edits for this module until Neu closes. New declared dependencies or sources prompt again.";
		case PROJECT -> "Remember for all modules in " + project.getFileName()
				+ ". Code edits run automatically. New declared dependencies or sources prompt again.";
		case AGENT -> "Send code and manifest to " + reviewer
				+ (modes.containsKey(Decision.SESSION) ? " this session. Run approved edits automatically." : " for this run.")
				+ " Ask on uncertainty.";
		default -> buildAction == null ? "Run this time only. Ask again on the next run." : "Review all code and downloads for this build.";
		};
		g.setFont(CODE.deriveFont(12f));
		g.setColor(NeoWindowChrome.TEXT);
		FontMetrics fm = g.getFontMetrics();
		int y = first.y + 47;
		while (!text.isEmpty() && y < approve.y - 7) {
			int n = Math.min(text.length(), (card.width - 36) / Math.max(1, fm.charWidth('M')));
			if (n < text.length() && text.lastIndexOf(' ', n) > 0) n = text.lastIndexOf(' ', n);
			g.drawString(text.substring(0, n), 18, y);
			text = text.substring(n).stripLeading();
			y += 16;
		}
	}

	private void button(Graphics2D g, Point mouse, Rectangle rect, String label) {
		boolean hover = rect.contains(mouse);
		g.setColor(rect == approve ? (hover ? NeoTheme.ACCENT_HOVER : NeoTheme.ACCENT)
				: (hover ? NeoTheme.BORDER : NeoTheme.PANEL_HOVER));
		g.fillRoundRect(rect.x, rect.y, rect.width, rect.height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		g.setColor(rect == approve ? Color.BLACK : NeoWindowChrome.TEXT);
		g.setFont(CODE.deriveFont(Font.BOLD));
		g.drawString(label, rect.x + (rect.width - g.getFontMetrics().stringWidth(label)) / 2, rect.y + 21);
	}

	@Override public synchronized void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isHovered() || !isFocused() || button != ButtonType.LEFT || isDestroyed()) return;
		if (graphicsPanel.getInputController().isManualMouseMode()) return;
		Point p = local(mouse);
		for (var mode : modes.entrySet()) {
			if (mode.getValue().contains(p)) { selected = mode.getKey(); return; }
		}
		if (approve.contains(p)) accepted = selected;
		if (accepted != Decision.CANCEL || cancel.contains(p) || close.contains(p)) destroy();
	}

	private void scroll(int rows) {
		first = Math.clamp((long) first + rows, 0, Math.max(0, lines.size() - page));
	}

	@Override public synchronized void onScroll(Vector2D mouse, int amount) {
		if (isFocused()) scroll(-amount * 3);
	}

	private synchronized boolean key(KeyEvent event) {
		if (!isFocused() || isDestroyed()) return false;
		if (event.getID() == KeyEvent.KEY_PRESSED) {
			switch (event.getKeyCode()) {
			case KeyEvent.VK_ENTER, KeyEvent.VK_ESCAPE -> destroy();
			case KeyEvent.VK_UP -> scroll(-1);
			case KeyEvent.VK_DOWN -> scroll(1);
			case KeyEvent.VK_PAGE_UP -> scroll(-page);
			case KeyEvent.VK_PAGE_DOWN -> scroll(page);
			case KeyEvent.VK_HOME -> first = 0;
			case KeyEvent.VK_END -> scroll(lines.size());
			}
		}
		return true;
	}
}
