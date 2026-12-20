package com.neoloom.gui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import com.jinteractive.gui.neo.NeoWindowChrome;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import javax.swing.Icon;

import com.jinteractive.gui.Display;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

/**
 * Neu's shared look and motion, lifted from {@link SpotlightDisplay}: OLED black
 * surfaces separated by hairlines, soft layered shadows, rounded controls tinted
 * with the accent color, and time based animation that runs at the same pace at
 * any frame rate. Every window draws through these so they all look and feel
 * like one app.
 */
public final class NeuUI {
	private NeuUI() {
	}

	// Palette
	public static final Color PANEL = Color.black;
	public static final Color HAIRLINE = NeoWindowChrome.HAIRLINE;
	public static final Color DIVIDER = NeoWindowChrome.DIVIDER;
	public static final Color SURFACE = new Color(255, 255, 255, 7);
	public static final Color SURFACE_BORDER = new Color(255, 255, 255, 22);
	public static final Color HOVER = new Color(255, 255, 255, 12);
	public static final Color INPUT = new Color(255, 255, 255, 6);
	public static final Color TEXT = NeoWindowChrome.TEXT;
	public static final Color MUTED = NeoWindowChrome.MUTED;
	public static final Color DIM = NeoWindowChrome.DIM;
	public static final Color GHOST = new Color(0x55555E);
	public static final Color KEYCAP_FILL = new Color(255, 255, 255, 10);
	public static final Color KEYCAP_BORDER = new Color(255, 255, 255, 28);
	public static final Color SUCCESS = new Color(0x4ADE80);
	public static final Color WARNING = new Color(0xFFB547);
	public static final Color DANGER = new Color(0xFF5C72);
	public static final Color INFO = new Color(0x4FC3F7);
	/** Standard-library modules: Spotlight rows, the project panel's lib/ folder. */
	public static final Color LIBRARY = new Color(0x2DC4B2);
	/** Outline of library module nodes on the canvas, as muted as the purple of other modules. */
	public static final Color LIBRARY_OUTLINE = new Color(0x1C8478);

	// Geometry. Arcs are diameters, as Java2D wants them.
	public static final int WINDOW_ARC = NeoWindowChrome.ARC;
	public static final int CARD_ARC = 20;
	public static final int CONTROL_ARC = 18;
	public static final int HEADER_HEIGHT = NeoWindowChrome.HEADER;
	public static final int FOOTER_HEIGHT = NeoWindowChrome.FOOTER;

	// Timing, in seconds
	private static final float OPEN_TIME = 0.18f;
	private static final float CLOSE_TIME = 0.12f;
	private static final float HOVER_SPEED = 22f;

	private static final boolean MAC = System.getProperty("os.name", "").toLowerCase().contains("mac");

	/** Label for the platform's command modifier plus {@code key}, e.g. "Cmd+S" or "Ctrl+S". */
	public static String shortcut(String key) {
		// Neu's mono face has no command glyph, so spell the modifier out
		return (MAC ? "Cmd+" : "Ctrl+") + key;
	}

	public static Color accent() {
		return Neu.neuColor != null ? Neu.neuColor : new Color(0x007ACC);
	}

	// Fonts, derived once from Neu's faces

	private static Font fontBase;
	private static Font titleFont, headingFont, bodyFont, smallFont, labelFont, buttonFont, keycapFont;

	private static void ensureFonts() {
		Font base = Neu.font_small;
		if (base == fontBase && titleFont != null)
			return;
		fontBase = base;
		Font bold = Neu.font_bold != null ? Neu.font_bold : base;
		titleFont = bold.deriveFont(Font.BOLD, 16f);
		headingFont = bold.deriveFont(Font.BOLD, 20f);
		bodyFont = base.deriveFont(Font.PLAIN, 13f);
		smallFont = base.deriveFont(Font.PLAIN, 11.5f);
		labelFont = base.deriveFont(Font.BOLD, 10.5f);
		buttonFont = base.deriveFont(Font.BOLD, 12.5f);
		keycapFont = base.deriveFont(Font.PLAIN, 11f);
	}

	public static Font titleFont() {
		ensureFonts();
		return titleFont;
	}

	public static Font headingFont() {
		ensureFonts();
		return headingFont;
	}

	public static Font bodyFont() {
		ensureFonts();
		return bodyFont;
	}

	public static Font smallFont() {
		ensureFonts();
		return smallFont;
	}

	public static Font labelFont() {
		ensureFonts();
		return labelFont;
	}

	public static Font buttonFont() {
		ensureFonts();
		return buttonFont;
	}

	public static Font keycapFont() {
		ensureFonts();
		return keycapFont;
	}

	// Math

	public static float damp(float current, float target, float speed, float dt) {
		return current + (target - current) * (1f - (float) Math.exp(-speed * dt));
	}

	static float slidePanelWidth(float current, float target, float dt) {
		float next = damp(current, target, 18f, Math.min(0.05f, dt));
		return Math.abs(next - target) < 0.5f ? target : next;
	}

	public static float easeOutCubic(float t) {
		float inv = 1f - clamp01(t);
		return 1f - inv * inv * inv;
	}

	public static float clamp01(float value) {
		return Math.max(0f, Math.min(1f, value));
	}

	public static Color withAlpha(Color color, float alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(),
				Math.round(clamp01(alpha) * color.getAlpha()));
	}

	public static Color mix(Color a, Color b, float t) {
		t = clamp01(t);
		return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
				Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
				Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t),
				Math.round(a.getAlpha() + (b.getAlpha() - a.getAlpha()) * t));
	}

	public static String fit(FontMetrics metrics, String text, int maxWidth) {
		if (text == null)
			return "";
		if (metrics.stringWidth(text) <= maxWidth)
			return text;
		String ellipsis = "...";
		int end = text.length();
		while (end > 0 && metrics.stringWidth(text.substring(0, end)) + metrics.stringWidth(ellipsis) > maxWidth) {
			end--;
		}
		return text.substring(0, end).trim() + ellipsis;
	}

	/** Baseline that vertically centers this font's text on {@code centerY}. */
	public static float baseline(FontMetrics metrics, float centerY) {
		return centerY + (metrics.getAscent() - metrics.getDescent()) / 2f;
	}

	public static RoundRectangle2D.Float round(Rectangle2D rect, float arc) {
		return new RoundRectangle2D.Float((float) rect.getX(), (float) rect.getY(), (float) rect.getWidth(),
				(float) rect.getHeight(), arc, arc);
	}

	/** Half a pixel in on every side, so a 1px stroke lands crisply inside the shape. */
	public static RoundRectangle2D.Float outline(Rectangle2D rect, float arc) {
		return new RoundRectangle2D.Float((float) rect.getX() + 0.5f, (float) rect.getY() + 0.5f,
				(float) rect.getWidth() - 1f, (float) rect.getHeight() - 1f, arc, arc);
	}

	public static void hints(Graphics2D g) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
	}

	/** Alpha of the composite currently on {@code g}, so nested fades multiply. */
	public static float currentAlpha(Graphics2D g) {
		Composite composite = g.getComposite();
		return composite instanceof AlphaComposite ? ((AlphaComposite) composite).getAlpha() : 1f;
	}

	public static void fade(Graphics2D g, float alpha) {
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, clamp01(alpha)));
	}

	/**
	 * Per-window animation clock: the open/close transition, plus named values
	 * that glide toward their targets (hover glows, selection highlights). Call
	 * {@link #frame()} once at the top of every draw.
	 */
	public static final class Motion {
		private float progress;
		private boolean closing;
		private long lastFrameNanos;
		private long openedNanos = System.nanoTime();
		private long closedNanos;
		private float dt = 1f / 60f;
		private int frameId;
		private final Map<Object, float[]> values = new HashMap<>();

		/** Advances the clock; returns the eased open amount, 0 hidden to 1 open. */
		public float frame() {
			long now = System.nanoTime();
			dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
			lastFrameNanos = now;
			progress = clamp01(progress + (closing ? -dt / CLOSE_TIME : dt / OPEN_TIME));

			// Values nobody asked for last frame belong to controls that are gone
			frameId++;
			Iterator<float[]> it = values.values().iterator();
			while (it.hasNext()) {
				if (it.next()[1] < frameId - 2)
					it.remove();
			}
			return eased();
		}

		/** Starts (or resumes) opening. Reopening while closing turns right around. */
		public void open() {
			if (progress <= 0f) {
				lastFrameNanos = 0;
				openedNanos = System.nanoTime();
				values.clear();
			}
			closing = false;
		}

		public void close() {
			if (!closing)
				closedNanos = System.nanoTime();
			closing = true;
		}

		public boolean isClosing() {
			return closing;
		}

		/** True once a close has fully played out; time to really destroy. */
		public boolean finished() {
			// The fallback covers windows that stop being painted mid-close
			return closing && (progress <= 0f || System.nanoTime() - closedNanos > 600_000_000L);
		}

		/** Whether clicks and keys should land: open far enough and not on the way out. */
		public boolean interactive() {
			return !closing && progress > 0.5f;
		}

		public float progress() {
			return progress;
		}

		public float eased() {
			return easeOutCubic(progress);
		}

		public float dt() {
			return dt;
		}

		/** Seconds since the window started opening. */
		public float sinceOpen() {
			return (System.nanoTime() - openedNanos) / 1e9f;
		}

		/** A 0..1 glow that follows {@code hovered} with the shared hover speed. */
		public float hover(Object key, boolean hovered) {
			return glide(key, hovered && !closing ? 1f : 0f, HOVER_SPEED);
		}

		/** Glides the value stored under {@code key} toward {@code target}. */
		public float glide(Object key, float target, float speed) {
			float[] slot = values.get(key);
			if (slot == null) {
				slot = new float[] { target, frameId };
				values.put(key, slot);
				return target;
			}
			slot[0] = damp(slot[0], target, speed, dt);
			if (Math.abs(slot[0] - target) < 0.001f)
				slot[0] = target;
			slot[1] = frameId;
			return slot[0];
		}

		/** Like {@link #glide} but starts from {@code from} the first time it's seen. */
		public float glideFrom(Object key, float from, float target, float speed) {
			if (!values.containsKey(key))
				values.put(key, new float[] { from, frameId });
			return glide(key, target, speed);
		}

		/** Forgets a glided value, so the next glide snaps straight to its target. */
		public void reset(Object key) {
			values.remove(key);
		}
	}

	/** Stable hover key for a control identified by its label and position. */
	public static String key(String label, Rectangle2D rect) {
		return label + "@" + Math.round(rect.getX()) + "," + Math.round(rect.getY());
	}

	// Window chrome

	/**
	 * Dims the app behind a window, rises it into place and fades it in. Call on
	 * a {@code create()}d copy of the graphics, already translated to the
	 * window's bounds the way {@link Display#paint} leaves it.
	 */
	public static void enterWindow(Graphics2D g, Display display, float width, float height, float eased) {
		enterWindow(g, display, width, height, eased, true);
	}

	public static void enterWindow(Graphics2D g, Display display, float width, float height, float eased,
			boolean scrim) {
		hints(g);
		if (scrim)
			scrim(g, display, eased);
		g.translate(width / 2f, height / 2f + 10f * (1f - eased));
		float scale = 0.965f + 0.035f * eased;
		g.scale(scale, scale);
		g.translate(-width / 2f, -height / 2f);
		fade(g, currentAlpha(g) * eased);
	}

	/** Darkens the whole viewport behind {@code display}, in its local space. */
	public static void scrim(Graphics2D g, Display display, float eased) {
		int screenWidth = Math.max(1, display.graphicsPanel.getWidth());
		int screenHeight = Math.max(1, display.graphicsPanel.getHeight());
		Vector2D topLeft = display.getCamera().screenToWorld(new Vector2D(0, 0)).clone();
		Vector2D bottomRight = display.getCamera().screenToWorld(new Vector2D(screenWidth, screenHeight)).clone();
		g.setColor(new Color(0, 0, 0, Math.round(150 * clamp01(eased))));
		g.fill(new Rectangle2D.Float(topLeft.x - display.bounds.position.x - 2,
				topLeft.y - display.bounds.position.y - 2, bottomRight.x - topLeft.x + 4,
				bottomRight.y - topLeft.y + 4));
	}

	/** Soft layered drop shadow under a rounded rectangle. */
	public static void shadow(Graphics2D g, float x, float y, float width, float height, float arc) {
		for (int i = 8; i >= 1; i--) {
			float spread = i * 3f;
			g.setColor(new Color(0, 0, 0, 11));
			g.fill(new RoundRectangle2D.Float(x - spread, y - spread + i * 1.5f, width + spread * 2,
					height + spread * 2, arc + spread * 2, arc + spread * 2));
		}
	}

	/** The window body: shadow, true black and a hairline edge. */
	public static void shell(Graphics2D g, float width, float height) {
		shadow(g, 0, 0, width, height, WINDOW_ARC);
		g.setColor(PANEL);
		g.fill(new RoundRectangle2D.Float(0, 0, width, height, WINDOW_ARC, WINDOW_ARC));
		g.setStroke(new BasicStroke(1f));
		g.setColor(HAIRLINE);
		g.draw(new RoundRectangle2D.Float(0.5f, 0.5f, width - 1, height - 1, WINDOW_ARC, WINDOW_ARC));
	}

	/** Shape of the window body, for clipping content to the rounded corners. */
	public static Shape shellShape(float width, float height) {
		return new RoundRectangle2D.Float(0, 0, width, height, WINDOW_ARC, WINDOW_ARC);
	}

	/**
	 * Title row with an optional icon tile and subtitle, and a divider beneath.
	 * Returns the x where the title text starts.
	 */
	public static int header(Graphics2D g, float width, int height, String title, String subtitle, Icon icon,
			Color tint) {
		return NeoWindowChrome.header(g, Math.round(width), height, 58, title, subtitle, icon,
				tint != null ? tint : accent(), Neu.font_small);
	}

	/** Places a close button in the top-right of a header of {@code headerHeight}. */
	public static void placeClose(Rectangle bounds, float width, int headerHeight) {
		int size = NeoWindowChrome.BUTTON;
		bounds.setBounds(Math.round(width) - 18 - size, (headerHeight - size) / 2, size, size);
	}

	/** Round close button: quiet until hovered, then the X brightens and the disc lights. */
	public static void closeButton(Graphics2D g, Rectangle2D bounds, float hover) {
		NeoWindowChrome.control(g, bounds, clamp01(hover), true);
	}

	public enum ButtonStyle {
		/** Filled accent: the one thing the window wants you to do. */
		PRIMARY,
		/** Glass fill with a hairline. */
		SECONDARY,
		/** No chrome until hovered. */
		GHOST,
		/** Quiet red text that lights up when hovered. */
		DANGER,
		/** Filled red, for confirming something destructive. */
		DANGER_FILLED
	}

	public static void button(Graphics2D g, Rectangle2D rect, String label, ButtonStyle style, float hover) {
		button(g, rect, label, null, style, hover, true);
	}

	public static void button(Graphics2D g, Rectangle2D rect, String label, Icon icon, ButtonStyle style,
			float hover, boolean enabled) {
		Color accent = accent();
		Color textColor;
		float h = enabled ? hover : 0f;
		RoundRectangle2D.Float shape = round(rect, CONTROL_ARC);
		switch (style) {
		case PRIMARY -> {
			Color fill = enabled ? mix(accent, Color.white, 0.14f * h) : withAlpha(accent, 0.35f);
			if (enabled && h > 0.01f) {
				// Soft glow that blooms on hover
				g.setColor(withAlpha(accent, 0.22f * h));
				g.fill(round(new Rectangle2D.Double(rect.getX() - 3, rect.getY() - 3, rect.getWidth() + 6,
						rect.getHeight() + 6), CONTROL_ARC + 6));
			}
			g.setColor(fill);
			g.fill(shape);
			textColor = readableOn(accent);
		}
		case DANGER_FILLED -> {
			g.setColor(enabled ? mix(DANGER, Color.white, 0.14f * h) : withAlpha(DANGER, 0.35f));
			g.fill(shape);
			textColor = Color.black;
		}
		case SECONDARY -> {
			g.setColor(withAlpha(Color.white, 0.05f + 0.08f * h));
			g.fill(shape);
			g.setStroke(new BasicStroke(1f));
			g.setColor(mix(HAIRLINE, new Color(255, 255, 255, 60), h));
			g.draw(outline(rect, CONTROL_ARC));
			textColor = enabled ? mix(TEXT, Color.white, h) : DIM;
		}
		case GHOST -> {
			g.setColor(withAlpha(Color.white, 0.10f * h));
			g.fill(shape);
			textColor = enabled ? mix(MUTED, TEXT, h) : DIM;
		}
		case DANGER -> {
			g.setColor(withAlpha(DANGER, 0.16f * h));
			g.fill(shape);
			textColor = enabled ? mix(new Color(0xD06A78), DANGER, h) : DIM;
		}
		default -> textColor = TEXT;
		}

		if (label == null || label.isEmpty()) {
			if (icon != null)
				icon.paintIcon(null, g, (int) Math.round(rect.getCenterX() - icon.getIconWidth() / 2.0),
						(int) Math.round(rect.getCenterY() - icon.getIconHeight() / 2.0));
			return;
		}
		g.setFont(buttonFont());
		FontMetrics metrics = g.getFontMetrics();
		String text = fit(metrics, label, (int) rect.getWidth() - 10 - (icon != null ? icon.getIconWidth() + 6 : 0));
		int contentWidth = metrics.stringWidth(text) + (icon != null ? icon.getIconWidth() + 6 : 0);
		float x = (float) (rect.getX() + (rect.getWidth() - contentWidth) / 2f);
		if (icon != null) {
			icon.paintIcon(null, g, Math.round(x), (int) Math.round(rect.getCenterY() - icon.getIconHeight() / 2.0));
			x += icon.getIconWidth() + 6;
		}
		g.setColor(textColor);
		g.drawString(text, x, baseline(metrics, (float) rect.getCenterY()));
	}

	/** Black or white, whichever reads better on {@code background}. */
	public static Color readableOn(Color background) {
		double luminance = (0.2126 * background.getRed() + 0.7152 * background.getGreen()
				+ 0.0722 * background.getBlue()) / 255.0;
		return luminance > 0.55 ? Color.black : Color.white;
	}

	/**
	 * Text field chrome. {@code focus} is a 0..1 glide: the border warms to the
	 * accent and a soft ring blooms around it.
	 */
	public static void input(Graphics2D g, Rectangle2D rect, float focus, boolean error) {
		Color ring = error ? DANGER : accent();
		if (focus > 0.01f) {
			g.setColor(withAlpha(ring, 0.18f * focus));
			g.fill(round(new Rectangle2D.Double(rect.getX() - 3, rect.getY() - 3, rect.getWidth() + 6,
					rect.getHeight() + 6), CONTROL_ARC + 6));
		}
		g.setColor(PANEL);
		g.fill(round(rect, CONTROL_ARC));
		g.setColor(INPUT);
		g.fill(round(rect, CONTROL_ARC));
		g.setStroke(new BasicStroke(1f));
		Color border = error ? withAlpha(DANGER, 0.8f) : HAIRLINE;
		g.setColor(mix(border, withAlpha(ring, 0.9f), focus));
		g.draw(outline(rect, CONTROL_ARC));
	}

	/**
	 * Text caret that glides to {@code targetX} and pulses softly, staying solid
	 * for half a second after each edit. {@code sinceEdit} is in seconds.
	 */
	public static void caret(Graphics2D g, Motion motion, float targetX, float top, float height, float sinceEdit) {
		float x = motion.glide("caret", targetX, 40f);
		float alpha = sinceEdit < 0.5f ? 1f
				: 0.5f + 0.5f * (float) Math.cos((sinceEdit - 0.5f) * Math.PI * 2 / 1.1f);
		g.setColor(withAlpha(accent(), clamp01(alpha * 1.4f - 0.2f)));
		g.fill(new RoundRectangle2D.Float(x, top, 2f, height, 2, 2));
	}

	/** Selected-text wash behind a run of text. */
	public static void textSelection(Graphics2D g, float x, float top, float width, float height) {
		g.setColor(withAlpha(accent(), 0.38f));
		g.fill(new RoundRectangle2D.Float(x - 1, top, width + 2, height, 6, 6));
	}

	/** Grouping surface: a faint glass fill with a hairline. */
	public static void card(Graphics2D g, Rectangle2D rect) {
		card(g, rect, 0f);
	}

	public static void card(Graphics2D g, Rectangle2D rect, float hover) {
		g.setColor(withAlpha(Color.white, 0.03f + 0.03f * hover));
		g.fill(round(rect, CARD_ARC));
		g.setStroke(new BasicStroke(1f));
		g.setColor(mix(SURFACE_BORDER, new Color(255, 255, 255, 48), hover));
		g.draw(outline(rect, CARD_ARC));
	}

	/** Opaque floating surface for menus and popovers, lifted off the page by a shadow. */
	public static void popup(Graphics2D g, Rectangle2D rect) {
		float x = (float) rect.getX();
		float y = (float) rect.getY();
		float w = (float) rect.getWidth();
		float h = (float) rect.getHeight();
		shadow(g, x, y, w, h, CARD_ARC);
		g.setColor(new Color(0x0B0B0D));
		g.fill(round(rect, CARD_ARC));
		g.setStroke(new BasicStroke(1f));
		g.setColor(HAIRLINE);
		g.draw(outline(rect, CARD_ARC));
	}

	/**
	 * Drop-down entrance for a popup: scales down from its top edge and fades in.
	 * Applies to {@code g}; pair with a {@code create()}d copy.
	 */
	public static void popIn(Graphics2D g, Rectangle2D rect, float eased) {
		float originX = (float) rect.getCenterX();
		float originY = (float) rect.getY();
		g.translate(originX, originY - 6f * (1f - eased));
		float scale = 0.96f + 0.04f * eased;
		g.scale(scale, scale);
		g.translate(-originX, -originY);
		fade(g, currentAlpha(g) * eased);
	}

	/** Spotlight's selection: accent wash, accent hairline and a small bar on the left. */
	public static void selection(Graphics2D g, Rectangle2D rect, float strength) {
		selection(g, rect, strength, true);
	}

	public static void selection(Graphics2D g, Rectangle2D rect, float strength, boolean bar) {
		if (strength <= 0.01f)
			return;
		Color accent = accent();
		g.setColor(withAlpha(accent, 0.22f * strength));
		g.fill(round(rect, CARD_ARC));
		g.setStroke(new BasicStroke(1f));
		g.setColor(withAlpha(accent, 0.45f * strength));
		g.draw(outline(rect, CARD_ARC));
		if (bar) {
			float barHeight = (float) Math.min(18, rect.getHeight() - 12) * strength;
			g.setColor(withAlpha(accent, strength));
			g.fill(new RoundRectangle2D.Float((float) rect.getX() + 3, (float) rect.getCenterY() - barHeight / 2f, 3,
					barHeight, 3, 3));
		}
	}

	/** A compact, single-line option in a dialog list. */
	static void optionRow(Graphics2D g, int y, int width, int height, String label, boolean selected, boolean hovered) {
		Rectangle row = new Rectangle(0, y + 1, width, height - 2);
		if (selected)
			selection(g, row, 1f);
		else if (hovered)
			hoverFill(g, row, 1f);
		g.setColor(TEXT);
		g.drawString(label, 10, baseline(g.getFontMetrics(), y + height / 2f));
	}

	/** Soft row hover, matching Spotlight's list rows. */
	public static void hoverFill(Graphics2D g, Rectangle2D rect, float hover) {
		if (hover <= 0.01f)
			return;
		g.setColor(withAlpha(HOVER, hover));
		g.fill(round(rect, CARD_ARC));
	}

	public static void divider(Graphics2D g, int x, int y, int width) {
		g.setColor(DIVIDER);
		g.fillRect(x, y, width, 1);
	}

	public static void verticalDivider(Graphics2D g, int x, int y, int height) {
		g.setColor(DIVIDER);
		g.fillRect(x, y, 1, height);
	}

	/** Small caps section label, like Spotlight's RESULTS header. */
	public static void sectionLabel(Graphics2D g, String text, int x, int baseline) {
		g.setFont(labelFont());
		g.setColor(DIM);
		g.drawString(text.toUpperCase(java.util.Locale.ROOT), x, baseline);
	}

	/** Rounded checkbox whose accent fill and tick grow in with {@code checked} (0..1). */
	public static void checkbox(Graphics2D g, Rectangle2D box, float checked, float hover) {
		Color accent = accent();
		RoundRectangle2D.Float shape = round(box, 9);
		g.setColor(withAlpha(Color.white, 0.04f + 0.05f * hover));
		g.fill(shape);
		if (checked > 0.01f) {
			g.setColor(withAlpha(accent, checked));
			g.fill(shape);
		}
		g.setStroke(new BasicStroke(1f));
		g.setColor(mix(mix(HAIRLINE, new Color(255, 255, 255, 70), hover), accent, checked));
		g.draw(outline(box, 9));
		if (checked > 0.01f) {
			float x = (float) box.getX();
			float y = (float) box.getY();
			float w = (float) box.getWidth();
			float h = (float) box.getHeight();
			g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(withAlpha(readableOn(accent), checked));
			Path2D.Float tick = new Path2D.Float();
			tick.moveTo(x + w * 0.26f, y + h * 0.52f);
			tick.lineTo(x + w * 0.43f, y + h * 0.68f);
			tick.lineTo(x + w * 0.74f, y + h * 0.34f);
			g.draw(tick);
		}
	}

	/** Pill switch; the knob slides and the track fills with {@code on} (0..1). */
	public static void toggle(Graphics2D g, Rectangle2D rect, float on, float hover) {
		float x = (float) rect.getX();
		float y = (float) rect.getY();
		float w = (float) rect.getWidth();
		float h = (float) rect.getHeight();
		Color accent = accent();
		g.setColor(mix(withAlpha(Color.white, 0.10f + 0.05f * hover), accent, on));
		g.fill(new RoundRectangle2D.Float(x, y, w, h, h, h));
		float knob = h - 4;
		float knobX = x + 2 + (w - knob - 4) * on;
		g.setColor(new Color(0, 0, 0, 60));
		g.fill(new Ellipse2D.Float(knobX, y + 3, knob, knob));
		g.setColor(Color.white);
		g.fill(new Ellipse2D.Float(knobX, y + 2, knob, knob));
	}

	/** Slim scroll thumb, as in Spotlight. */
	public static void scrollThumb(Graphics2D g, float x, float y, float height) {
		g.setColor(new Color(255, 255, 255, 50));
		g.fill(new RoundRectangle2D.Float(x, y, 3, height, 3, 3));
	}

	/**
	 * Draws a scroll thumb for a list {@code contentHeight} tall shown in a
	 * {@code viewHeight} viewport scrolled by {@code scroll}.
	 */
	public static void scrollThumb(Graphics2D g, float x, float top, float viewHeight, float contentHeight,
			float scroll) {
		if (contentHeight <= viewHeight + 0.5f)
			return;
		float thumb = Math.max(24, viewHeight * viewHeight / contentHeight);
		float max = Math.max(1, contentHeight - viewHeight);
		float thumbY = top + (viewHeight - thumb) * clamp01(scroll / max);
		scrollThumb(g, x, thumbY + 2, thumb - 4);
	}

	/** Draws a keycap right-aligned to {@code rightX}; returns its left edge. */
	public static int keycap(Graphics2D g, String label, Icon icon, int rightX, int centerY) {
		g.setFont(keycapFont());
		FontMetrics metrics = g.getFontMetrics();
		int contentWidth = icon != null ? icon.getIconWidth() : metrics.stringWidth(label);
		int capWidth = Math.max(20, contentWidth + 12);
		int capHeight = 20;
		int x = rightX - capWidth;
		float top = centerY - capHeight / 2f;
		g.setColor(KEYCAP_FILL);
		g.fill(new RoundRectangle2D.Float(x, top, capWidth, capHeight, 10, 10));
		g.setColor(KEYCAP_BORDER);
		g.setStroke(new BasicStroke(1f));
		g.draw(new RoundRectangle2D.Float(x + 0.5f, top + 0.5f, capWidth - 1, capHeight - 1, 10, 10));
		if (icon != null) {
			icon.paintIcon(null, g, x + (capWidth - icon.getIconWidth()) / 2, centerY - icon.getIconHeight() / 2);
		} else {
			g.setColor(MUTED);
			g.drawString(label, x + (capWidth - contentWidth) / 2, baseline(metrics, centerY));
		}
		return x;
	}

	/** A keycap followed by a caption, Spotlight footer style; returns the x after it. */
	public static int hint(Graphics2D g, int x, int centerY, String key, String caption) {
		g.setFont(keycapFont());
		int capWidth = Math.max(20, g.getFontMetrics().stringWidth(key) + 12);
		keycap(g, key, null, x + capWidth, centerY);
		x += capWidth + 6;
		g.setFont(smallFont());
		FontMetrics metrics = g.getFontMetrics();
		g.setColor(DIM);
		g.drawString(caption, x, baseline(metrics, centerY));
		return x + metrics.stringWidth(caption) + 16;
	}

	/** Small tinted label right-aligned to {@code rightX}; returns its left edge. */
	public static int pill(Graphics2D g, String label, int rightX, int centerY, Color color) {
		g.setFont(labelFont());
		FontMetrics metrics = g.getFontMetrics();
		int pillWidth = metrics.stringWidth(label) + 14;
		int pillHeight = 20;
		int x = rightX - pillWidth;
		g.setColor(withAlpha(color, 0.16f));
		g.fill(new RoundRectangle2D.Float(x, centerY - pillHeight / 2f, pillWidth, pillHeight, pillHeight,
				pillHeight));
		g.setColor(color);
		g.drawString(label, x + 7, baseline(metrics, centerY));
		return x;
	}

	/** Same as {@link #pill} but anchored on its left edge; returns its right edge. */
	public static int pillAt(Graphics2D g, String label, int x, int centerY, Color color) {
		g.setFont(labelFont());
		int width = g.getFontMetrics().stringWidth(label) + 14;
		pill(g, label, x + width, centerY, color);
		return x + width;
	}

	public static void spinner(Graphics2D g, float centerX, float centerY, float radius) {
		float angle = (float) ((System.nanoTime() / 1e9 * 360.0) % 360.0);
		g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(new Color(255, 255, 255, 30));
		g.draw(new Ellipse2D.Float(centerX - radius, centerY - radius, radius * 2, radius * 2));
		g.setColor(accent());
		g.draw(new Arc2D.Float(centerX - radius, centerY - radius, radius * 2, radius * 2, -angle, 100,
				Arc2D.OPEN));
	}

	/** Thin progress track with an accent fill; indeterminate when {@code value < 0}. */
	public static void progress(Graphics2D g, Rectangle2D rect, float value, Color color) {
		float x = (float) rect.getX();
		float y = (float) rect.getY();
		float w = (float) rect.getWidth();
		float h = (float) rect.getHeight();
		g.setColor(withAlpha(Color.white, 0.08f));
		g.fill(new RoundRectangle2D.Float(x, y, w, h, h, h));
		Color fill = color != null ? color : accent();
		g.setColor(fill);
		if (value < 0) {
			float t = (float) ((System.nanoTime() / 1e9) % 1.2 / 1.2);
			float segment = w * 0.3f;
			float start = x - segment + (w + segment) * t;
			Shape saved = g.getClip();
			g.clip(new RoundRectangle2D.Float(x, y, w, h, h, h));
			g.fill(new RoundRectangle2D.Float(start, y, segment, h, h, h));
			g.setClip(saved);
		} else if (value > 0) {
			g.fill(new RoundRectangle2D.Float(x, y, Math.max(h, w * clamp01(value)), h, h, h));
		}
	}

	/** Icon tile, Spotlight row style. */
	public static void iconTile(Graphics2D g, Icon icon, float x, float y, float size, Color tint, float strength) {
		g.setColor(withAlpha(tint, 0.14f + 0.10f * strength));
		g.fill(new RoundRectangle2D.Float(x, y, size, size, Math.min(18, size * 0.56f), Math.min(18, size * 0.56f)));
		if (icon != null)
			icon.paintIcon(null, g, Math.round(x + (size - icon.getIconWidth()) / 2f),
					Math.round(y + (size - icon.getIconHeight()) / 2f));
	}

	/** Centers {@code text} in {@code rect} with the current font. */
	public static void centerText(Graphics2D g, String text, Rectangle2D rect) {
		FontMetrics metrics = g.getFontMetrics();
		g.drawString(text, (float) (rect.getX() + (rect.getWidth() - metrics.stringWidth(text)) / 2f),
				baseline(metrics, (float) rect.getCenterY()));
	}

	/**
	 * Fade-and-rise for content that just changed (a new page, a new tab). Returns
	 * the eased amount; applies the transform and alpha to {@code g}.
	 */
	public static float reveal(Graphics2D g, float secondsSinceChange) {
		float t = easeOutCubic(clamp01(secondsSinceChange / 0.22f));
		g.translate(0, 8f * (1f - t));
		fade(g, currentAlpha(g) * t);
		return t;
	}
}
