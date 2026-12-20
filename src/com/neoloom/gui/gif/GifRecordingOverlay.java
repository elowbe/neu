package com.neoloom.gui.gif;

import com.neoloom.gui.NeuUI;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;

import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * What the user sees while a GIF records: an outline just outside the region
 * and a control pill with the elapsed time, pause, stop and cancel. Drawn by
 * Neu like any other overlay, so it also shows over the Vulkan surface, and
 * left out of the captured frames.
 */
final class GifRecordingOverlay extends Display {
	private static final Color PILL = NeuUI.PANEL;
	private static final Color PILL_BORDER = NeuUI.HAIRLINE;
	private static final Color BUTTON = NeuUI.SURFACE;
	private static final Color BUTTON_HOVER = NeuUI.HOVER;
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color PAUSED = new Color(0xFFB020);
	private static final int PILL_HEIGHT = 44;
	private static final int BUTTON_HEIGHT = 30;

	private static final Icon PAUSE_ICON;
	private static final Icon PLAY_ICON;
	private static final Icon STOP_ICON;
	private static final Icon CANCEL_ICON;

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
		PAUSE_ICON = IconFontSwing.buildIcon(FontAwesome.PAUSE, 12, TEXT);
		PLAY_ICON = IconFontSwing.buildIcon(FontAwesome.PLAY, 12, TEXT);
		STOP_ICON = IconFontSwing.buildIcon(FontAwesome.STOP, 11, Color.WHITE);
		CANCEL_ICON = IconFontSwing.buildIcon(FontAwesome.TIMES, 14, TEXT);
	}

	private final GraphicsPanel panel;
	private final GifRecorder recorder;
	private final JComponent layeredPane;
	private final Rectangle region;
	private final Rectangle pauseButton = new Rectangle();
	private final Rectangle stopButton = new Rectangle();
	private final Rectangle cancelButton = new Rectangle();
	private volatile boolean finishing;

	// Layout from the last paint, read by draw and the mouse handlers.
	private volatile Rectangle regionOnCamera = new Rectangle();
	private String state = "";
	private int statusWidth;
	private int pauseWidth;
	private int stopWidth;

	/** {@code region} is in {@code layeredPane} points. */
	GifRecordingOverlay(GraphicsPanel panel, GifRecorder recorder, JComponent layeredPane, Rectangle region) {
		super(panel, panel.getCamera(4), new Box(0, 0, 1, 1));
		this.panel = panel;
		this.recorder = recorder;
		this.layeredPane = layeredPane;
		this.region = new Rectangle(region);
		focusable = false;
		movable = false;
		elevation = Integer.MAX_VALUE - 4;
	}

	/** Swaps the controls for a "finishing" note while the last frames are compressed. */
	void finishing() {
		finishing = true;
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D graphics) {
		if (GifRecorder.isPaintingFrame()) {
			return; // never part of the GIF itself
		}
		layout(graphics);
		super.paint(graphics);
	}

	/** Sizes the pill and parks it beside the region; the pill is this display's bounds. */
	private void layout(Graphics2D g) {
		Rectangle onPanel = SwingUtilities.convertRectangle(layeredPane, region, panel);
		onPanel.translate(-panel.getWidth() / 2, -panel.getHeight() / 2);
		regionOnCamera = onPanel;

		FontMetrics bold = g.getFontMetrics(Neu.font_small_bold);
		FontMetrics small = g.getFontMetrics(Neu.font_small);
		state = finishing ? "" : recorder.isPaused() ? "PAUSED" : "REC";
		statusWidth = 30 + bold.stringWidth(state) + (state.isEmpty() ? 0 : 8) + small.stringWidth("00:00.0");
		pauseWidth = BUTTON_HEIGHT + 4;
		stopWidth = 24 + bold.stringWidth("Stop") + 24;
		int controls = finishing ? 0 : 8 + pauseWidth + 6 + stopWidth + 6 + BUTTON_HEIGHT;
		int width = 14 + statusWidth + controls + 8;

		Rectangle r = onPanel;
		int halfW = panel.getWidth() / 2;
		int halfH = panel.getHeight() / 2;
		int x = r.x + (r.width - width) / 2;
		x = Math.max(-halfW + 8, Math.min(halfW - width - 8, x));
		int y = r.y + r.height + 12;
		if (y + PILL_HEIGHT > halfH - 8) {
			y = r.y - PILL_HEIGHT - 12;
		}
		if (y < -halfH + 8) {
			y = r.y + r.height - PILL_HEIGHT - 16; // the region fills the window: sit inside it
		}
		bounds.position.x = x;
		bounds.position.y = y;
		bounds.size.x = width;
		bounds.size.y = PILL_HEIGHT;
	}

	@Override
	public void draw(Graphics2D g) {
		Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		try {
			boolean paused = recorder.isPaused();
			Color edge = paused ? PAUSED : Neu.neuColor;
			int width = (int) bounds.size.x;

			// The origin is the pill's corner; the outline is placed in camera space.
			g.translate(-bounds.position.x, -bounds.position.y);
			drawOutline(g, regionOnCamera, edge);
			g.translate(bounds.position.x, bounds.position.y);

			g.setStroke(new BasicStroke(1f));
			g.setColor(PILL);
			g.fillRoundRect(0, 0, width, PILL_HEIGHT, PILL_HEIGHT, PILL_HEIGHT);
			g.setColor(PILL_BORDER);
			g.drawRoundRect(0, 0, width, PILL_HEIGHT, PILL_HEIGHT, PILL_HEIGHT);

			FontMetrics bold = g.getFontMetrics(Neu.font_small_bold);
			int baseline = (PILL_HEIGHT + bold.getAscent() - bold.getDescent()) / 2;
			float pulse = paused || finishing ? 1f : 0.55f + 0.45f * (float) Math.abs(Math.sin(System.nanoTime() / 4e8));
			g.setColor(new Color(edge.getRed(), edge.getGreen(), edge.getBlue(), Math.round(255 * pulse)));
			g.fillOval(16, (PILL_HEIGHT - 10) / 2, 10, 10);
			int tx = 34;
			if (!state.isEmpty()) {
				g.setFont(Neu.font_small_bold);
				g.setColor(edge);
				g.drawString(state, tx, baseline);
				tx += bold.stringWidth(state) + 8;
			}
			g.setFont(Neu.font_small);
			g.setColor(TEXT);
			g.drawString(finishing ? "Finishing…" : GifEditorDisplay.formatTime(recorder.elapsedMs()), tx, baseline);

			if (finishing) {
				pauseButton.setBounds(0, 0, 0, 0);
				stopButton.setBounds(0, 0, 0, 0);
				cancelButton.setBounds(0, 0, 0, 0);
				return;
			}
			int bx = 14 + statusWidth + 8;
			int by = (PILL_HEIGHT - BUTTON_HEIGHT) / 2;
			Point mouse = localMouse();
			pauseButton.setBounds(bx, by, pauseWidth, BUTTON_HEIGHT);
			stopButton.setBounds(pauseButton.x + pauseWidth + 6, by, stopWidth, BUTTON_HEIGHT);
			cancelButton.setBounds(stopButton.x + stopWidth + 6, by, BUTTON_HEIGHT, BUTTON_HEIGHT);

			drawButton(g, pauseButton, mouse, BUTTON, BUTTON_HOVER);
			Icon pauseIcon = paused ? PLAY_ICON : PAUSE_ICON;
			pauseIcon.paintIcon(null, g, pauseButton.x + (pauseButton.width - pauseIcon.getIconWidth()) / 2,
					pauseButton.y + (pauseButton.height - pauseIcon.getIconHeight()) / 2);

			drawButton(g, stopButton, mouse, Neu.neuColor, Neu.neuColor.brighter());
			STOP_ICON.paintIcon(null, g, stopButton.x + 12, stopButton.y + (BUTTON_HEIGHT - STOP_ICON.getIconHeight()) / 2);
			g.setFont(Neu.font_small_bold);
			g.setColor(Color.WHITE);
			g.drawString("Stop", stopButton.x + 30, stopButton.y + (BUTTON_HEIGHT + bold.getAscent() - bold.getDescent()) / 2);

			drawButton(g, cancelButton, mouse, BUTTON, BUTTON_HOVER);
			CANCEL_ICON.paintIcon(null, g, cancelButton.x + (BUTTON_HEIGHT - CANCEL_ICON.getIconWidth()) / 2,
					cancelButton.y + (BUTTON_HEIGHT - CANCEL_ICON.getIconHeight()) / 2);
		} finally {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
		}
	}

	/** Drawn just outside the region so it can never end up in a frame. */
	private void drawOutline(Graphics2D g, Rectangle r, Color edge) {
		int x = r.x - 2;
		int y = r.y - 2;
		int w = r.width + 3;
		int h = r.height + 3;
		g.setColor(new Color(edge.getRed(), edge.getGreen(), edge.getBlue(), 150));
		g.setStroke(new BasicStroke(1.5f));
		g.drawRect(x, y, w, h);
		g.setColor(edge);
		g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		int c = Math.min(18, Math.min(w, h) / 3);
		x -= 1;
		y -= 1;
		w += 2;
		h += 2;
		g.drawPolyline(new int[] { x, x, x + c }, new int[] { y + c, y, y }, 3);
		g.drawPolyline(new int[] { x + w - c, x + w, x + w }, new int[] { y, y, y + c }, 3);
		g.drawPolyline(new int[] { x, x, x + c }, new int[] { y + h - c, y + h, y + h }, 3);
		g.drawPolyline(new int[] { x + w - c, x + w, x + w }, new int[] { y + h, y + h, y + h - c }, 3);
	}

	private static void drawButton(Graphics2D g, Rectangle r, Point mouse, Color fill, Color hover) {
		g.setColor(r.contains(mouse) ? hover : fill);
		g.fillRoundRect(r.x, r.y, r.width, r.height, r.height, r.height);
	}

	private Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new Point((int) mouse.x, (int) mouse.y);
	}

	@Override
	public void think(Float delta) {
		Point mouse = localMouse();
		boolean overButton = pauseButton.contains(mouse) || stopButton.contains(mouse) || cancelButton.contains(mouse);
		hoverCursor = overButton ? graphicsPanel.getHand() : graphicsPanel.getDef();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !isHovered() || finishing) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (pauseButton.contains(local.x, local.y)) {
			SwingUtilities.invokeLater(recorder::togglePause);
		} else if (stopButton.contains(local.x, local.y)) {
			SwingUtilities.invokeLater(recorder::stop);
		} else if (cancelButton.contains(local.x, local.y)) {
			SwingUtilities.invokeLater(recorder::cancel);
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}
}
