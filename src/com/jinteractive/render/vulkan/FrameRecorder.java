package com.jinteractive.render.vulkan;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-renderer recording state shared by every {@link VulkanGraphics2D} of a
 * frame: the draw list, texture and glyph caches, stencil clip bookkeeping and
 * a few caches that make repeated text cheap.
 */
final class FrameRecorder {
	final DrawList dl = new DrawList();
	final TextureCache textures;
	final GlyphCache glyphs = new GlyphCache();
	long frame;
	GraphicsConfiguration configuration;

	// ---- stencil clip: which clip currently lives in stencil bit 7, and where
	long clipIdCounter;
	long activeClipId;
	int activeClipX, activeClipY, activeClipW, activeClipH;

	// ---- scratch geometry
	final PathData path = new PathData();
	final PathData path2 = new PathData();
	final PathData clipPath = new PathData();

	/** Java2D graphics used only to produce FontMetrics identical to the old renderer's. */
	private final Graphics2D metricsGraphics;
	private AffineTransform metricsTransform = new AffineTransform();
	private Object metricsAa, metricsFm;

	FrameRecorder(int maxTextureDimension) {
		textures = new TextureCache(maxTextureDimension);
		metricsGraphics = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
	}

	/** Starts a new frame and returns the root graphics, set up like Swing's paint graphics. */
	VulkanGraphics2D begin(int fbWidth, int fbHeight, double scale, int logicalWidth, int logicalHeight,
			Color background, Color foreground, Font font, GraphicsConfiguration gc) {
		frame++;
		configuration = gc;
		dl.reset(fbWidth, fbHeight);
		textures.beginFrame(dl, frame);
		glyphs.beginFrame();
		activeClipId = 0;
		activeClipX = activeClipY = activeClipW = activeClipH = 0;
		Color bg = background == null ? Color.black : background;
		dl.clearR = bg.getRed() / 255f;
		dl.clearG = bg.getGreen() / 255f;
		dl.clearB = bg.getBlue() / 255f;
		dl.clearA = 1f;
		if (layoutCache.size() > 6000) {
			layoutCache.clear();
		}
		return new VulkanGraphics2D(this, scale, logicalWidth, logicalHeight, bg, foreground, font);
	}

	/** Finishes recording: queues glyph atlas uploads. */
	void end() {
		glyphs.flush(dl);
	}

	FontMetrics metrics(Font font, AffineTransform frcTransform, Object textAa, Object fm) {
		Graphics2D g = metricsGraphics;
		if (!frcTransform.equals(metricsTransform)) {
			metricsTransform = new AffineTransform(frcTransform);
			g.setTransform(metricsTransform);
		}
		if (textAa != metricsAa) {
			metricsAa = textAa;
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, textAa);
		}
		if (fm != metricsFm) {
			metricsFm = fm;
			g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, fm);
		}
		return g.getFontMetrics(font);
	}

	GraphicsConfiguration configuration() {
		if (configuration != null) {
			return configuration;
		}
		return GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
	}

	// ------------------------------------------------------------------
	// Text layout cache: glyph codes + positions per (string, font, frc)
	// ------------------------------------------------------------------

	static final class Layout {
		final int[] codes;
		final float[] positions; // x, y pairs (n + 1 entries)
		final int count;

		Layout(int[] codes, float[] positions, int count) {
			this.codes = codes;
			this.positions = positions;
			this.count = count;
		}
	}

	private static final class LayoutKey {
		final String text;
		final Font font;
		final double a, b, c, d;
		final boolean aa, fm;
		final int hash;

		LayoutKey(String text, Font font, double a, double b, double c, double d, boolean aa, boolean fm) {
			this.text = text;
			this.font = font;
			this.a = a;
			this.b = b;
			this.c = c;
			this.d = d;
			this.aa = aa;
			this.fm = fm;
			int h = text.hashCode() * 31 + font.hashCode();
			h = h * 31 + Double.hashCode(a);
			h = h * 31 + Double.hashCode(d);
			h = h * 31 + Double.hashCode(b) + Double.hashCode(c) * 7;
			this.hash = h * 4 + (aa ? 2 : 0) + (fm ? 1 : 0);
		}

		@Override
		public int hashCode() {
			return hash;
		}

		@Override
		public boolean equals(Object o) {
			if (!(o instanceof LayoutKey)) {
				return false;
			}
			LayoutKey k = (LayoutKey) o;
			return hash == k.hash && a == k.a && b == k.b && c == k.c && d == k.d && aa == k.aa && fm == k.fm
					&& text.equals(k.text) && font.equals(k.font);
		}
	}

	private final HashMap<LayoutKey, Layout> layoutCache = new HashMap<LayoutKey, Layout>();

	Layout layout(String text, Font font, FontRenderContext frc, boolean aa, boolean fm) {
		AffineTransform t = frc.getTransform();
		LayoutKey key = new LayoutKey(text, font, t.getScaleX(), t.getShearY(), t.getShearX(), t.getScaleY(), aa, fm);
		Layout l = layoutCache.get(key);
		if (l == null) {
			GlyphVector gv = font.createGlyphVector(frc, text);
			int n = gv.getNumGlyphs();
			int[] codes = gv.getGlyphCodes(0, n, null);
			float[] pos = gv.getGlyphPositions(0, n + 1, null);
			l = new Layout(codes, pos, n);
			layoutCache.put(key, l);
		}
		return l;
	}

	// ------------------------------------------------------------------
	// Gradient lookup textures
	// ------------------------------------------------------------------

	static final int GRADIENT_SIZE = 256;

	private final Map<String, BufferedImage> gradients = new LinkedHashMap<String, BufferedImage>(64, 0.75f, true) {
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> eldest) {
			return size() > 256;
		}
	};

	/** 256x1 straight-alpha lookup texture for the given stops. */
	BufferedImage gradient(float[] fractions, Color[] colors) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < fractions.length; i++) {
			sb.append(fractions[i]).append(':').append(colors[i].getRGB()).append(',');
		}
		String key = sb.toString();
		BufferedImage img = gradients.get(key);
		if (img == null) {
			img = new BufferedImage(GRADIENT_SIZE, 1, BufferedImage.TYPE_INT_ARGB);
			for (int x = 0; x < GRADIENT_SIZE; x++) {
				float t = x / (float) (GRADIENT_SIZE - 1);
				int i = 0;
				while (i < fractions.length - 2 && t > fractions[i + 1]) {
					i++;
				}
				float f0 = fractions[i], f1 = fractions[Math.min(i + 1, fractions.length - 1)];
				float u = f1 > f0 ? Math.max(0f, Math.min(1f, (t - f0) / (f1 - f0))) : (t >= f1 ? 1f : 0f);
				if (t <= fractions[0]) {
					u = 0;
					i = 0;
				}
				Color a = colors[i], b = colors[Math.min(i + 1, colors.length - 1)];
				if (t >= fractions[fractions.length - 1]) {
					a = b = colors[colors.length - 1];
				}
				int ca = Math.round(a.getAlpha() + (b.getAlpha() - a.getAlpha()) * u);
				int cr = Math.round(a.getRed() + (b.getRed() - a.getRed()) * u);
				int cg = Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * u);
				int cb = Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * u);
				img.setRGB(x, 0, ca << 24 | cr << 16 | cg << 8 | cb);
			}
			gradients.put(key, img);
		}
		return img;
	}
}
