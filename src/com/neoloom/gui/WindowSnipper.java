package com.neoloom.gui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.function.Consumer;

import javax.swing.JComponent;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

import com.jinteractive.main.Fonts;
import com.neoloom.main.Neu;

/**
 * Lets the user drag out a region of the Neu window and hands it back as an
 * image. The window is frozen into a picture when the snip starts, shown under a
 * dark veil on the window's glass pane, and the selection is cut from that
 * picture at full display resolution.
 * <p>
 * The window paints itself into the picture, so no screen-recording permission
 * is needed and nothing outside Neu is ever captured.
 */
public final class WindowSnipper extends JComponent {
	private static final long serialVersionUID = 1L;

	/** Drags shorter than this on both axes count as a click, which snips the whole window. */
	private static final int CLICK_SLOP = 4;
	private static final Color VEIL = new Color(0, 0, 0, 120);
	private static final Color PILL = new Color(0x0B0E14);
	private static final Color PILL_BORDER = new Color(0x30363D);
	private static final Color HINT = new Color(0xF0F6FC);

	private final JRootPane root;
	private final Component previousGlass;
	private final Component focusBack;
	private final BufferedImage frame;
	private final double scale;
	private final Consumer<BufferedImage> onSnip;
	private final Runnable onCancel;
	private Point anchor;
	private Point current;
	private boolean done;

	private WindowSnipper(JRootPane root, Component focusBack, BufferedImage frame, double scale,
			Consumer<BufferedImage> onSnip, Runnable onCancel) {
		this.root = root;
		this.previousGlass = root.getGlassPane();
		this.focusBack = focusBack;
		this.frame = frame;
		this.scale = scale;
		this.onSnip = onSnip;
		this.onCancel = onCancel;
		setOpaque(false);
		setFocusable(true);
		setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));

		MouseAdapter mouse = new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent e) {
				if (SwingUtilities.isRightMouseButton(e)) {
					cancel();
					return;
				}
				anchor = current = e.getPoint();
				repaint();
			}

			@Override
			public void mouseDragged(MouseEvent e) {
				if (anchor != null) {
					current = e.getPoint();
					repaint();
				}
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				if (anchor == null || SwingUtilities.isRightMouseButton(e)) {
					return;
				}
				current = e.getPoint();
				Rectangle selection = selection();
				boolean click = selection.width < CLICK_SLOP && selection.height < CLICK_SLOP;
				finish(click ? new Rectangle(0, 0, getWidth(), getHeight()) : selection);
			}
		};
		addMouseListener(mouse);
		addMouseMotionListener(mouse);
		addKeyListener(new KeyAdapter() {
			@Override
			public void keyPressed(KeyEvent e) {
				if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
					cancel();
				} else if (e.getKeyCode() == KeyEvent.VK_ENTER) {
					finish(new Rectangle(0, 0, getWidth(), getHeight()));
				}
				e.consume();
			}
		});
	}

	/**
	 * Starts a snip over the window holding {@code inWindow}. Runs on the Swing
	 * thread whatever thread calls it.
	 *
	 * @param prepare  run just before the window is captured, for example to
	 *                 hide the chat panel; may be null
	 * @param restore  run right after the capture; may be null
	 * @param onSnip   receives the selected region at display resolution
	 * @param onCancel run if the user presses Esc or right-clicks; may be null
	 */
	public static void begin(Component inWindow, Runnable prepare, Runnable restore, Consumer<BufferedImage> onSnip,
			Runnable onCancel) {
		SwingUtilities.invokeLater(() -> {
			JRootPane root = SwingUtilities.getRootPane(inWindow);
			if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0
					|| root.getGlassPane() instanceof WindowSnipper) {
				if (onCancel != null) {
					onCancel.run();
				}
				return;
			}
			double scale = displayScale(root);
			BufferedImage frame;
			if (prepare != null) {
				prepare.run();
			}
			try {
				frame = capture(root, scale);
			} finally {
				if (restore != null) {
					restore.run();
				}
			}
			WindowSnipper snipper = new WindowSnipper(root, inWindow, frame, scale, onSnip, onCancel);
			root.setGlassPane(snipper);
			snipper.setVisible(true);
			snipper.requestFocusInWindow();
		});
	}

	/** Paints the window's contents (menu bar and content pane) into an image {@code scale} times its size. */
	static BufferedImage capture(JRootPane root, double scale) {
		JComponent content = root.getLayeredPane();
		int w = Math.max(1, (int) Math.round(content.getWidth() * scale));
		int h = Math.max(1, (int) Math.round(content.getHeight() * scale));
		BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		try {
			g.setColor(content.getBackground() == null ? Color.BLACK : content.getBackground());
			g.fillRect(0, 0, w, h);
			g.scale(scale, scale);
			g.setClip(0, 0, content.getWidth(), content.getHeight());
			content.paint(g);
		} finally {
			g.dispose();
		}
		return image;
	}

	/**
	 * The part of {@code frame} under {@code selection}, given in window points;
	 * the frame is {@code scale} pixels per point. Null if the selection misses
	 * the frame.
	 */
	static BufferedImage crop(BufferedImage frame, Rectangle selection, double scale) {
		int x = (int) Math.floor(selection.x * scale);
		int y = (int) Math.floor(selection.y * scale);
		int right = (int) Math.ceil((selection.x + selection.width) * scale);
		int bottom = (int) Math.ceil((selection.y + selection.height) * scale);
		Rectangle pixels = new Rectangle(x, y, right - x, bottom - y)
				.intersection(new Rectangle(0, 0, frame.getWidth(), frame.getHeight()));
		if (pixels.isEmpty()) {
			return null;
		}
		BufferedImage out = new BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.drawImage(frame, -pixels.x, -pixels.y, null);
		g.dispose();
		return out;
	}

	private static double displayScale(Component c) {
		GraphicsConfiguration config = c.getGraphicsConfiguration();
		double scale = config == null ? 1 : config.getDefaultTransform().getScaleX();
		return scale > 0 ? scale : 1;
	}

	private Rectangle selection() {
		if (anchor == null || current == null) {
			return new Rectangle();
		}
		int x = Math.max(0, Math.min(anchor.x, current.x));
		int y = Math.max(0, Math.min(anchor.y, current.y));
		int right = Math.min(getWidth(), Math.max(anchor.x, current.x));
		int bottom = Math.min(getHeight(), Math.max(anchor.y, current.y));
		return new Rectangle(x, y, Math.max(0, right - x), Math.max(0, bottom - y));
	}

	private void finish(Rectangle selection) {
		if (done) {
			return;
		}
		// The glass pane covers the layered pane exactly, so its points are frame points.
		BufferedImage snip = crop(frame, selection, scale);
		close();
		if (snip == null) {
			if (onCancel != null) {
				onCancel.run();
			}
		} else {
			onSnip.accept(snip);
		}
	}

	private void cancel() {
		if (done) {
			return;
		}
		close();
		if (onCancel != null) {
			onCancel.run();
		}
	}

	private void close() {
		done = true;
		setVisible(false);
		root.setGlassPane(previousGlass);
		previousGlass.setVisible(false);
		root.repaint();
		if (focusBack != null) {
			focusBack.requestFocusInWindow();
		}
	}

	@Override
	protected void paintComponent(Graphics graphics) {
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			int w = getWidth();
			int h = getHeight();
			// The frozen frame, so what is selected is exactly what gets snipped.
			g.drawImage(frame, 0, 0, w, h, null);
			Rectangle sel = selection();
			g.setColor(VEIL);
			if (sel.isEmpty()) {
				g.fillRect(0, 0, w, h);
			} else {
				g.fillRect(0, 0, w, sel.y);
				g.fillRect(0, sel.y + sel.height, w, h - sel.y - sel.height);
				g.fillRect(0, sel.y, sel.x, sel.height);
				g.fillRect(sel.x + sel.width, sel.y, w - sel.x - sel.width, sel.height);
				g.setColor(Neu.neuColor);
				g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
						new float[] { 6f, 4f }, 0f));
				g.drawRect(sel.x, sel.y, sel.width, sel.height);
				drawSizeLabel(g, sel);
			}
			drawHint(g, w);
		} finally {
			g.dispose();
		}
	}

	private Font font(float size, int style) {
		Font base = Fonts.FONT != null ? Fonts.FONT : getFont();
		return base == null ? new Font(Font.SANS_SERIF, style, (int) size) : base.deriveFont(style, size);
	}

	private void drawSizeLabel(Graphics2D g, Rectangle sel) {
		String text = Math.round(sel.width * scale) + " × " + Math.round(sel.height * scale);
		g.setFont(font(11f, Font.PLAIN));
		FontMetrics fm = g.getFontMetrics();
		int pw = fm.stringWidth(text) + 12;
		int ph = fm.getHeight() + 4;
		int x = sel.x;
		int y = sel.y + sel.height + 6;
		if (y + ph > getHeight()) {
			y = Math.max(0, sel.y - ph - 6);
		}
		g.setComposite(AlphaComposite.SrcOver);
		g.setColor(PILL);
		g.fillRoundRect(x, y, pw, ph, 8, 8);
		g.setColor(HINT);
		g.drawString(text, x + 6, y + 2 + fm.getAscent());
	}

	private void drawHint(Graphics2D g, int w) {
		String text = "Drag to snip a region  ·  click or Enter for the whole window  ·  Esc to cancel";
		g.setFont(font(12f, Font.PLAIN));
		FontMetrics fm = g.getFontMetrics();
		int pw = fm.stringWidth(text) + 28;
		int ph = fm.getHeight() + 14;
		int x = (w - pw) / 2;
		int y = 18;
		Rectangle sel = selection();
		if (sel.intersects(new Rectangle(x, y, pw, ph))) {
			// Out of the way of the selection.
			y = getHeight() - ph - 18;
		}
		g.setStroke(new BasicStroke(1f));
		g.setColor(PILL);
		g.fillRoundRect(x, y, pw, ph, ph, ph);
		g.setColor(PILL_BORDER);
		g.drawRoundRect(x, y, pw, ph, ph, ph);
		g.setColor(HINT);
		g.drawString(text, x + 14, y + (ph + fm.getAscent() - fm.getDescent()) / 2);
	}
}
