package com.neoloom.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.util.Locale;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

/**
 * CPU, GPU and RAM usage meters pinned to the right end of the tab bar. Bars stay
 * neutral until a resource is under pressure; the label and percentage always
 * carry the reading, so the colour is never the only signal.
 */
public class SystemStatusDisplay extends Display {
	private static final long serialVersionUID = 1L;

	private static final int METER_WIDTH = 58;
	private static final int METER_GAP = 12;
	private static final int RAM_METER_WIDTH = 72;
	private static final int METERS = 3;
	private static final int RAM = 2;
	private static final int WIDTH = METER_WIDTH * (METERS - 1) + RAM_METER_WIDTH + METER_GAP * (METERS - 1);
	private static final int RIGHT_INSET = 12;
	private static final int TAB_CLEARANCE = 12;
	private static final int MIN_WINDOW_WIDTH = 640;
	private static final int TEXT_BASELINE = 18;
	private static final int BAR_Y = 24;
	private static final int BAR_HEIGHT = 2;
	private static final float BAR_SPEED = 8f;
	private static final float WARNING_LEVEL = 0.75f;
	private static final float CRITICAL_LEVEL = 0.9f;

	// OLED palette, matching the tab bar
	private static final Color TEXT = new Color(0xEDEDF0);
	private static final Color TEXT_DIM = new Color(0x8C8C96);
	private static final Color TRACK = new Color(255, 255, 255, 24);
	private static final Color FILL = new Color(0xC4C4CC);
	private static final Color WARNING = new Color(0xFFB547);
	private static final Color CRITICAL = new Color(0xFF466D);

	private final TabBarDisplay tabBar;
	private final SystemUsageSampler sampler = new SystemUsageSampler();
	private final String[] labels = { "CPU", "GPU", "RAM" };
	private final float[] usage = { SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.UNAVAILABLE,
			SystemUsageSampler.UNAVAILABLE };
	private final float[] barLevel = new float[METERS];
	private float ramGigabytesLeft = SystemUsageSampler.UNAVAILABLE;
	private Font meterFont;
	private Font meterFontBase;

	public SystemStatusDisplay(GraphicsPanel graphicsPanel, TabBarDisplay tabBar) {
		super(graphicsPanel, tabBar.getCamera(), new Box(0, 0, WIDTH, TabBarDisplay.HEIGHT));
		this.tabBar = tabBar;
		focusable = false;
		movable = false;
		// Sits on the tab bar, so it has to paint after it
		elevation = 4;
		syncLayout();
		sampler.start();
	}

	/** Narrow windows give the whole bar back to the tabs. */
	private boolean fitsWindow() {
		return tabBar.bounds.size.x >= MIN_WINDOW_WIDTH;
	}

	private void syncLayout() {
		tabBar.reservedRight = fitsWindow() ? WIDTH + RIGHT_INSET + TAB_CLEARANCE : 0;
		bounds.size.set(WIDTH, TabBarDisplay.HEIGHT);
		bounds.position.set(tabBar.bounds.position.x + tabBar.bounds.size.x - WIDTH - RIGHT_INSET,
				tabBar.bounds.position.y);
	}

	@Override
	public void think(Float delta) {
		syncLayout();
		usage[0] = sampler.cpu;
		usage[1] = sampler.gpu;
		usage[RAM] = sampler.ram;
		ramGigabytesLeft = sampler.ramGigabytesLeft;
		for (int i = 0; i < METERS; i++) {
			float target = Math.max(0f, usage[i]);
			barLevel[i] += (target - barLevel[i]) * (1f - (float) Math.exp(-BAR_SPEED * delta));
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		syncLayout();
		if (!fitsWindow()) {
			return;
		}
		Font base = Neu.font_small;
		if (base != meterFontBase) {
			meterFontBase = base;
			meterFont = base.deriveFont(Font.PLAIN, 11f);
		}
		Font oldFont = g2d.getFont();
		Object oldAntialiasing = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object oldTextAntialiasing = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g2d.setFont(meterFont);

		int x = 0;
		for (int i = 0; i < METERS; i++) {
			int width = i == RAM ? RAM_METER_WIDTH : METER_WIDTH;
			String reading = i == RAM ? formatGigabytes(ramGigabytesLeft) : formatPercent(usage[i]);
			drawMeter(g2d, labels[i], reading, usage[i], barLevel[i], x, width);
			x += width + METER_GAP;
		}

		g2d.setFont(oldFont);
		if (oldAntialiasing != null) {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, oldAntialiasing);
		}
		if (oldTextAntialiasing != null) {
			g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, oldTextAntialiasing);
		}
	}

	private void drawMeter(Graphics2D g2d, String label, String reading, float value, float level, int x, int width) {
		FontMetrics metrics = g2d.getFontMetrics();
		g2d.setColor(TEXT_DIM);
		g2d.drawString(label, x, TEXT_BASELINE);
		g2d.setColor(value == SystemUsageSampler.UNAVAILABLE ? TEXT_DIM : TEXT);
		g2d.drawString(reading, x + width - metrics.stringWidth(reading), TEXT_BASELINE);

		g2d.setColor(TRACK);
		g2d.fill(new RoundRectangle2D.Float(x, BAR_Y, width, BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT));
		float fillWidth = width * level;
		if (fillWidth >= 0.5f) {
			g2d.setColor(fillColor(value));
			g2d.fill(new RoundRectangle2D.Float(x, BAR_Y, Math.max(BAR_HEIGHT, fillWidth), BAR_HEIGHT, BAR_HEIGHT,
					BAR_HEIGHT));
		}
	}

	static String formatPercent(float value) {
		return value == SystemUsageSampler.UNAVAILABLE ? "--" : Math.round(value * 100f) + "%";
	}

	static String formatGigabytes(float gigabytes) {
		return gigabytes == SystemUsageSampler.UNAVAILABLE ? "--" : String.format(Locale.ROOT, "%.1fGB", gigabytes);
	}

	static Color fillColor(float value) {
		if (value >= CRITICAL_LEVEL) {
			return CRITICAL;
		}
		return value >= WARNING_LEVEL ? WARNING : FILL;
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}
}
