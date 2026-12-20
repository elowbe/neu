package com.neoloom.gui.gif;

import com.neoloom.gui.NeuUI;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.function.Consumer;

import javax.swing.JComponent;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

/**
 * First step of a GIF recording: drag out the part of the Neu window to
 * record, adjust it with the handles, then start.
 * <p>
 * Drawn by Neu like its other overlays rather than on the window's glass
 * pane: a visible glass pane makes the Vulkan renderer hide its native
 * surface, and that hand-off can leave the window unrefreshed or blank.
 * Mouse and key events are queued and handled while drawing, so all state
 * lives on one thread.
 */
final class GifRegionSelector extends Display implements KeyListener {
	private static final int MIN_SIZE = 32;
	private static final int CLICK_SLOP = 4;
	private static final int HANDLE = 9;
	private static final int HANDLE_REACH = 8;
	private static final Color VEIL = new Color(0, 0, 0, 140);
	private static final Color PILL = NeuUI.PANEL;
	private static final Color PILL_BORDER = NeuUI.HAIRLINE;
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color BUTTON = NeuUI.SURFACE;
	private static final Color BUTTON_HOVER = NeuUI.HOVER;

	private enum Drag {
		NONE, CREATE, MOVE, N, S, E, W, NE, NW, SE, SW
	}

	private final GraphicsPanel panel;
	private final JComponent layeredPane;
	private final Consumer<Rectangle> onStart;
	private final Runnable onCancel;

	// Drawing-thread state.
	private Rectangle selection; // panel points
	private Drag drag = Drag.NONE;
	private Point anchor;
	private Rectangle dragStart;
	private final Rectangle recordButton = new Rectangle();
	private final Rectangle cancelButton = new Rectangle();

	// Handed over from the input threads, consumed while drawing.
	private volatile Point pendingPress;
	private volatile boolean pendingRelease;
	private volatile boolean pendingStart;
	private volatile boolean pendingCancel;
	private volatile boolean pendingWholeWindow;
	private volatile int cursorType = Cursor.CROSSHAIR_CURSOR;
	private volatile boolean done;

	private GifRegionSelector(GraphicsPanel panel, JComponent layeredPane, Rectangle initial,
			Consumer<Rectangle> onStart, Runnable onCancel) {
		super(panel, panel.getCamera(4), new Box(0, 0, 1, 1));
		this.panel = panel;
		this.layeredPane = layeredPane;
		this.onStart = onStart;
		this.onCancel = onCancel;
		if (initial != null) {
			Rectangle onPanel = SwingUtilities.convertRectangle(layeredPane, initial, panel);
			if (new Rectangle(0, 0, panel.getWidth(), panel.getHeight()).contains(onPanel)) {
				selection = onPanel;
			}
		}
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 1;
		panel.addKeyListener(this);
	}

	/**
	 * Shows the selector over {@code panel}. Runs on the Swing thread whatever
	 * thread calls it.
	 *
	 * @param initial  the last region recorded, offered again; may be null
	 * @param onStart  receives the chosen region in window (layered pane) points
	 * @param onCancel run if the user backs out
	 */
	static void begin(GraphicsPanel panel, Rectangle initial, Consumer<Rectangle> onStart, Runnable onCancel) {
		SwingUtilities.invokeLater(() -> {
			JRootPane root = SwingUtilities.getRootPane(panel);
			if (root == null || panel.getWidth() <= 0 || panel.getHeight() <= 0) {
				onCancel.run();
				return;
			}
			GifRegionSelector selector = new GifRegionSelector(panel, root.getLayeredPane(), initial, onStart,
					onCancel);
			selector.bringToFront();
			selector.takeFocus();
		});
	}

	// ------------------------------------------------------------ input (other threads)

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (done) {
			return;
		}
		if (button == ButtonType.RIGHT) {
			pendingCancel = true;
		} else if (button == ButtonType.LEFT) {
			pendingPress = localMouse();
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			pendingRelease = true;
		}
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (done) {
			return;
		}
		switch (e.getKeyCode()) {
		case KeyEvent.VK_ESCAPE -> pendingCancel = true;
		case KeyEvent.VK_ENTER -> pendingStart = true;
		case KeyEvent.VK_A -> {
			if (e.isMetaDown() || e.isControlDown()) {
				pendingWholeWindow = true;
			}
		}
		default -> {
			return;
		}
		}
		e.consume();
	}

	@Override
	public void keyTyped(KeyEvent e) {
	}

	@Override
	public void keyReleased(KeyEvent e) {
	}

	@Override
	public void think(Float delta) {
		int type = cursorType;
		hoverCursor = type == Cursor.HAND_CURSOR ? graphicsPanel.getHand() : Cursor.getPredefinedCursor(type);
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public boolean blocksCameraZoomAt(Vector2D point) {
		return !done;
	}

	private Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new Point((int) mouse.x, (int) mouse.y);
	}

	// ------------------------------------------------------------ state (drawing thread)

	private void handleInput(Point mouse) {
		if (pendingCancel) {
			pendingCancel = false;
			finish(null);
			return;
		}
		if (pendingStart) {
			pendingStart = false;
			finish(selection != null && selection.width >= MIN_SIZE && selection.height >= MIN_SIZE ? selection
					: whole());
			return;
		}
		if (pendingWholeWindow) {
			pendingWholeWindow = false;
			selection = whole();
		}
		Point press = pendingPress;
		if (press != null) {
			pendingPress = null;
			if (selection != null && drag == Drag.NONE && recordButton.contains(press)) {
				finish(selection);
				return;
			}
			if (selection != null && drag == Drag.NONE && cancelButton.contains(press)) {
				finish(null);
				return;
			}
			drag = dragAt(press);
			anchor = press;
			dragStart = selection == null ? null : new Rectangle(selection);
			if (drag == Drag.CREATE) {
				selection = null;
			}
		}
		boolean released = pendingRelease || (drag != Drag.NONE && !panel.getInputController().lmd);
		if (drag != Drag.NONE) {
			dragTo(mouse);
		}
		if (released) {
			pendingRelease = false;
			if (drag == Drag.CREATE) {
				boolean click = Math.abs(mouse.x - anchor.x) < CLICK_SLOP && Math.abs(mouse.y - anchor.y) < CLICK_SLOP;
				if (click) {
					// A click keeps the region already chosen, or takes the whole window if none.
					selection = dragStart != null ? dragStart : whole();
				} else if (selection == null || selection.width < MIN_SIZE || selection.height < MIN_SIZE) {
					selection = dragStart;
				}
			}
			drag = Drag.NONE;
		}
	}

	private Rectangle whole() {
		return new Rectangle(0, 0, panel.getWidth(), panel.getHeight());
	}

	private Drag dragAt(Point p) {
		if (selection == null) {
			return Drag.CREATE;
		}
		Rectangle s = selection;
		boolean left = Math.abs(p.x - s.x) <= HANDLE_REACH;
		boolean right = Math.abs(p.x - (s.x + s.width)) <= HANDLE_REACH;
		boolean top = Math.abs(p.y - s.y) <= HANDLE_REACH;
		boolean bottom = Math.abs(p.y - (s.y + s.height)) <= HANDLE_REACH;
		boolean withinX = p.x >= s.x - HANDLE_REACH && p.x <= s.x + s.width + HANDLE_REACH;
		boolean withinY = p.y >= s.y - HANDLE_REACH && p.y <= s.y + s.height + HANDLE_REACH;
		if (top && left) {
			return Drag.NW;
		}
		if (top && right) {
			return Drag.NE;
		}
		if (bottom && left) {
			return Drag.SW;
		}
		if (bottom && right) {
			return Drag.SE;
		}
		if (top && withinX) {
			return Drag.N;
		}
		if (bottom && withinX) {
			return Drag.S;
		}
		if (left && withinY) {
			return Drag.W;
		}
		if (right && withinY) {
			return Drag.E;
		}
		return s.contains(p) ? Drag.MOVE : Drag.CREATE;
	}

	private void dragTo(Point p) {
		int w = panel.getWidth();
		int h = panel.getHeight();
		int px = Math.max(0, Math.min(w, p.x));
		int py = Math.max(0, Math.min(h, p.y));
		if (drag == Drag.CREATE) {
			int x = Math.min(anchor.x, px);
			int y = Math.min(anchor.y, py);
			selection = new Rectangle(x, y, Math.abs(px - anchor.x), Math.abs(py - anchor.y));
			return;
		}
		Rectangle s = dragStart;
		if (drag == Drag.MOVE) {
			int x = Math.max(0, Math.min(w - s.width, s.x + p.x - anchor.x));
			int y = Math.max(0, Math.min(h - s.height, s.y + p.y - anchor.y));
			selection = new Rectangle(x, y, s.width, s.height);
			return;
		}
		int left = s.x;
		int top = s.y;
		int right = s.x + s.width;
		int bottom = s.y + s.height;
		if (drag == Drag.W || drag == Drag.NW || drag == Drag.SW) {
			left = Math.min(px, right - MIN_SIZE);
		}
		if (drag == Drag.E || drag == Drag.NE || drag == Drag.SE) {
			right = Math.max(px, left + MIN_SIZE);
		}
		if (drag == Drag.N || drag == Drag.NW || drag == Drag.NE) {
			top = Math.min(py, bottom - MIN_SIZE);
		}
		if (drag == Drag.S || drag == Drag.SW || drag == Drag.SE) {
			bottom = Math.max(py, top + MIN_SIZE);
		}
		selection = new Rectangle(left, top, right - left, bottom - top);
	}

	private void updateCursor(Point p) {
		if (drag == Drag.NONE && selection != null && (recordButton.contains(p) || cancelButton.contains(p))) {
			cursorType = Cursor.HAND_CURSOR;
			return;
		}
		Drag over = drag != Drag.NONE ? drag : dragAt(p);
		cursorType = switch (over) {
		case MOVE -> Cursor.MOVE_CURSOR;
		case N -> Cursor.N_RESIZE_CURSOR;
		case S -> Cursor.S_RESIZE_CURSOR;
		case E -> Cursor.E_RESIZE_CURSOR;
		case W -> Cursor.W_RESIZE_CURSOR;
		case NE -> Cursor.NE_RESIZE_CURSOR;
		case NW -> Cursor.NW_RESIZE_CURSOR;
		case SE -> Cursor.SE_RESIZE_CURSOR;
		case SW -> Cursor.SW_RESIZE_CURSOR;
		default -> Cursor.CROSSHAIR_CURSOR;
		};
	}

	/** Closes the selector; {@code region} is in panel points, or null to cancel. */
	private void finish(Rectangle region) {
		if (done) {
			return;
		}
		done = true;
		Rectangle chosen = region == null ? null : SwingUtilities.convertRectangle(panel, region, layeredPane);
		destroy();
		// After this frame, so the selector is gone from the first recorded frame.
		SwingUtilities.invokeLater(() -> {
			if (chosen == null) {
				onCancel.run();
			} else {
				onStart.accept(chosen);
			}
		});
	}

	@Override
	public void destroy() {
		if (destroyed) {
			return;
		}
		done = true;
		panel.removeKeyListener(this);
		super.destroy();
	}

	// ------------------------------------------------------------ painting

	@Override
	public void paint(Graphics2D graphics) {
		if (GifRecorder.isPaintingFrame()) {
			return;
		}
		bounds.position.x = -panel.getWidth() / 2f;
		bounds.position.y = -panel.getHeight() / 2f;
		bounds.size.x = panel.getWidth();
		bounds.size.y = panel.getHeight();
		super.paint(graphics);
	}

	@Override
	public void draw(Graphics2D g) {
		if (done) {
			return;
		}
		Point mouse = localMouse();
		handleInput(mouse);
		if (done) {
			return;
		}
		updateCursor(mouse);
		Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Font savedFont = g.getFont();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		try {
			int w = panel.getWidth();
			int h = panel.getHeight();
			Rectangle s = selection;
			g.setColor(VEIL);
			if (s == null || s.isEmpty()) {
				g.fillRect(0, 0, w, h);
				recordButton.setBounds(0, 0, 0, 0);
				cancelButton.setBounds(0, 0, 0, 0);
				drawHint(g, w, "Drag to choose what to record  ·  click for the whole window  ·  Esc to cancel");
				return;
			}
			g.fillRect(0, 0, w, s.y);
			g.fillRect(0, s.y + s.height, w, h - s.y - s.height);
			g.fillRect(0, s.y, s.x, s.height);
			g.fillRect(s.x + s.width, s.y, w - s.x - s.width, s.height);

			g.setColor(Neu.neuColor);
			g.setStroke(new BasicStroke(2f));
			g.drawRect(s.x, s.y, s.width, s.height);
			if (drag == Drag.NONE || drag == Drag.MOVE) {
				drawHandles(g, s);
			}
			drawSizeLabel(g, s);
			if (drag == Drag.NONE) {
				drawToolbar(g, s, w, h, mouse);
			} else {
				recordButton.setBounds(0, 0, 0, 0);
				cancelButton.setBounds(0, 0, 0, 0);
			}
		} finally {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
			g.setFont(savedFont);
		}
	}

	private void drawHandles(Graphics2D g, Rectangle s) {
		int[] xs = { s.x, s.x + s.width / 2, s.x + s.width };
		int[] ys = { s.y, s.y + s.height / 2, s.y + s.height };
		g.setStroke(new BasicStroke(1.5f));
		for (int ix = 0; ix < 3; ix++) {
			for (int iy = 0; iy < 3; iy++) {
				if (ix == 1 && iy == 1) {
					continue;
				}
				int x = xs[ix] - HANDLE / 2;
				int y = ys[iy] - HANDLE / 2;
				g.setColor(Color.WHITE);
				g.fillRoundRect(x, y, HANDLE, HANDLE, 3, 3);
				g.setColor(Neu.neuColor);
				g.drawRoundRect(x, y, HANDLE, HANDLE, 3, 3);
			}
		}
	}

	private void drawSizeLabel(Graphics2D g, Rectangle s) {
		Rectangle pixels = GifRecorder.capturePixels(s, GifRecorder.displayScale(panel));
		String text = pixels.width + " × " + pixels.height;
		g.setFont(Neu.font_small.deriveFont(11f));
		FontMetrics fm = g.getFontMetrics();
		int pw = fm.stringWidth(text) + 14;
		int ph = fm.getHeight() + 6;
		int x = s.x + 6;
		int y = s.y + 6;
		if (s.width < pw + 12 || s.height < ph + 12) {
			y = Math.max(0, s.y - ph - 6);
		}
		g.setColor(PILL);
		g.fillRoundRect(x, y, pw, ph, ph, ph);
		g.setColor(TEXT);
		g.drawString(text, x + 7, y + 3 + fm.getAscent());
	}

	private void drawToolbar(Graphics2D g, Rectangle s, int w, int h, Point mouse) {
		g.setFont(Neu.font_small_bold.deriveFont(13f));
		FontMetrics bold = g.getFontMetrics();
		String record = "Start Recording";
		String cancel = "Cancel";
		int buttonHeight = 32;
		int recordWidth = bold.stringWidth(record) + 44;
		int cancelWidth = bold.stringWidth(cancel) + 28;
		int pillWidth = 8 + recordWidth + 6 + cancelWidth + 8;
		int pillHeight = buttonHeight + 16;

		int x = s.x + (s.width - pillWidth) / 2;
		x = Math.max(8, Math.min(w - pillWidth - 8, x));
		int y = s.y + s.height + 12;
		if (y + pillHeight > h - 8) {
			y = s.y - pillHeight - 12;
		}
		if (y < 8) {
			y = s.y + s.height - pillHeight - 12; // the selection fills the window: sit inside it
		}
		g.setStroke(new BasicStroke(1f));
		g.setColor(PILL);
		g.fillRoundRect(x, y, pillWidth, pillHeight, pillHeight, pillHeight);
		g.setColor(PILL_BORDER);
		g.drawRoundRect(x, y, pillWidth, pillHeight, pillHeight, pillHeight);

		recordButton.setBounds(x + 8, y + 8, recordWidth, buttonHeight);
		cancelButton.setBounds(recordButton.x + recordWidth + 6, y + 8, cancelWidth, buttonHeight);

		g.setColor(recordButton.contains(mouse) ? Neu.neuColor.brighter() : Neu.neuColor);
		g.fillRoundRect(recordButton.x, recordButton.y, recordButton.width, recordButton.height, buttonHeight,
				buttonHeight);
		g.setColor(Color.WHITE);
		int dot = 10;
		g.fillOval(recordButton.x + 14, recordButton.y + (buttonHeight - dot) / 2, dot, dot);
		int baseline = recordButton.y + (buttonHeight + bold.getAscent() - bold.getDescent()) / 2;
		g.drawString(record, recordButton.x + 32, baseline);

		g.setColor(cancelButton.contains(mouse) ? BUTTON_HOVER : BUTTON);
		g.fillRoundRect(cancelButton.x, cancelButton.y, cancelButton.width, cancelButton.height, buttonHeight,
				buttonHeight);
		g.setColor(TEXT);
		g.drawString(cancel, cancelButton.x + 14, baseline);

		// Keyboard hint just under the pill, out of the way of the buttons.
		g.setFont(Neu.font_small.deriveFont(11f));
		FontMetrics small = g.getFontMetrics();
		String keys = "Enter to start  ·  drag the edges to adjust  ·  Esc to cancel";
		int kx = x + (pillWidth - small.stringWidth(keys)) / 2;
		int ky = y + pillHeight + 6 + small.getAscent();
		if (ky + small.getDescent() > h - 4) {
			ky = y - 6 - small.getDescent();
		}
		g.setColor(new Color(0, 0, 0, 160));
		g.fillRoundRect(kx - 8, ky - small.getAscent() - 3, small.stringWidth(keys) + 16, small.getHeight() + 6,
				10, 10);
		g.setColor(MUTED);
		g.drawString(keys, kx, ky);
	}

	private void drawHint(Graphics2D g, int w, String text) {
		g.setFont(Neu.font_small.deriveFont(12f));
		FontMetrics fm = g.getFontMetrics();
		int pw = fm.stringWidth(text) + 28;
		int ph = fm.getHeight() + 14;
		int x = (w - pw) / 2;
		int y = 40;
		g.setStroke(new BasicStroke(1f));
		g.setColor(PILL);
		g.fillRoundRect(x, y, pw, ph, ph, ph);
		g.setColor(PILL_BORDER);
		g.drawRoundRect(x, y, pw, ph, ph, ph);
		g.setColor(TEXT);
		g.drawString(text, x + 14, y + (ph + fm.getAscent() - fm.getDescent()) / 2);
	}
}
