package com.jinteractive.render.vulkan;

import static org.lwjgl.system.MemoryUtil.memIntBuffer;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * Glyph atlas. Glyphs are rasterized by Java2D at their final device size, so
 * shapes, hinting and antialiasing match what Java2D would have drawn, and are
 * then reused as textured quads.
 * <p>
 * Page 0 also holds a small opaque white block that solid fills sample, so
 * text and flat shapes share one texture and batch together.
 */
final class GlyphCache {
	static final int PAGE_SIZE = 1024;
	/** Reset the whole atlas at the start of a frame once it grows past this. */
	private static final int MAX_PAGES = 12;
	private static final int PAD = 1;

	static final class Glyph {
		Page page;
		float u0, v0, u1, v1;
		/** Device pixel offset of the bitmap's top-left from the glyph origin. */
		int offX, offY, w, h;
		boolean empty;
		/** Bitmap carries its own colour (emoji); draw untinted. */
		boolean color;
	}

	static final class Page {
		final BufferedImage image;
		final int[] data;
		final TextureRef texture;
		final Graphics2D g;
		int shelfY, shelfH, cursorX;
		int dirtyX0 = Integer.MAX_VALUE, dirtyY0 = Integer.MAX_VALUE, dirtyX1, dirtyY1;
		boolean full;

		Page(int index) {
			image = new BufferedImage(PAGE_SIZE, PAGE_SIZE, BufferedImage.TYPE_INT_ARGB);
			data = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
			texture = new TextureRef(PAGE_SIZE, PAGE_SIZE, TextureRef.FORMAT_BGRA, TextureRef.SWIZZLE_IDENTITY, false,
					"glyphs" + index);
			g = image.createGraphics();
			full = true;
		}

		void markDirty(int x, int y, int w, int h) {
			dirtyX0 = Math.min(dirtyX0, x);
			dirtyY0 = Math.min(dirtyY0, y);
			dirtyX1 = Math.max(dirtyX1, x + w);
			dirtyY1 = Math.max(dirtyY1, y + h);
		}

		/** Shelf packing; returns {x, y} or null when the page is full. */
		int[] allocate(int w, int h) {
			if (w > PAGE_SIZE || h > PAGE_SIZE) {
				return null;
			}
			if (cursorX + w > PAGE_SIZE) {
				shelfY += shelfH;
				shelfH = 0;
				cursorX = 0;
			}
			if (shelfY + h > PAGE_SIZE) {
				return null;
			}
			int[] at = { cursorX, shelfY };
			cursorX += w;
			shelfH = Math.max(shelfH, h);
			return at;
		}

		void clear() {
			java.util.Arrays.fill(data, 0);
			shelfY = shelfH = cursorX = 0;
			dirtyX0 = dirtyY0 = Integer.MAX_VALUE;
			dirtyX1 = dirtyY1 = 0;
		}
	}

	/** Glyphs of one font at one device size and rendering mode. */
	static final class Strike {
		final Font font;
		final double scale;
		final boolean aa, fm;
		final FontRenderContext frc;
		final HashMap<Integer, Glyph> glyphs = new HashMap<Integer, Glyph>();

		Strike(Font font, double scale, boolean aa, boolean fm) {
			this.font = font;
			this.scale = scale;
			this.aa = aa;
			this.fm = fm;
			this.frc = new FontRenderContext(AffineTransform.getScaleInstance(scale, scale),
					aa ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON : RenderingHints.VALUE_TEXT_ANTIALIAS_OFF,
					fm ? RenderingHints.VALUE_FRACTIONALMETRICS_ON : RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
		}
	}

	private static final class StrikeKey {
		final Font font;
		final long scaleBits;
		final boolean aa, fm;
		final int hash;

		StrikeKey(Font font, double scale, boolean aa, boolean fm) {
			this.font = font;
			this.scaleBits = Double.doubleToLongBits(scale);
			this.aa = aa;
			this.fm = fm;
			this.hash = (font.hashCode() * 31 + Long.hashCode(scaleBits)) * 4 + (aa ? 2 : 0) + (fm ? 1 : 0);
		}

		@Override
		public int hashCode() {
			return hash;
		}

		@Override
		public boolean equals(Object o) {
			if (!(o instanceof StrikeKey)) {
				return false;
			}
			StrikeKey k = (StrikeKey) o;
			return k.scaleBits == scaleBits && k.aa == aa && k.fm == fm && k.font.equals(font);
		}
	}

	final ArrayList<Page> pages = new ArrayList<Page>();
	/** Pages holding glyphs since the last reset; the rest are cleared spares. */
	private int used;
	private final HashMap<StrikeKey, Strike> strikes = new HashMap<StrikeKey, Strike>();
	/** Lookup key reused for the common hit path. */
	private Font lastFont;
	private double lastScale;
	private boolean lastAa, lastFm;
	private Strike lastStrike;

	/** UV of the centre of the white block on page 0. */
	float whiteU, whiteV;

	GlyphCache() {
		addPage();
	}

	TextureRef whiteTexture() {
		return pages.get(0).texture;
	}

	private Page addPage() {
		Page p = new Page(pages.size());
		pages.add(p);
		used = pages.size();
		if (pages.size() == 1) {
			reserveWhite(p);
		}
		return p;
	}

	private void reserveWhite(Page p) {
		int[] at = p.allocate(8, 8);
		for (int y = 1; y < 7; y++) {
			for (int x = 1; x < 7; x++) {
				p.data[(at[1] + y) * PAGE_SIZE + at[0] + x] = 0xFFFFFFFF;
			}
		}
		// Sample the exact centre so neither nearest nor linear filtering reaches the edge.
		whiteU = (at[0] + 4f) / PAGE_SIZE;
		whiteV = (at[1] + 4f) / PAGE_SIZE;
		p.markDirty(at[0], at[1], 8, 8);
	}

	/** Called before recording a frame: start over if the atlas grew too large. */
	void beginFrame() {
		if (used > MAX_PAGES) {
			strikes.clear();
			used = 1;
			lastStrike = null;
			for (Page p : pages) {
				p.clear();
			}
			reserveWhite(pages.get(0));
			// Keep the page objects (and their GPU textures) for reuse.
		}
	}

	Strike strike(Font font, double scale, boolean aa, boolean fm) {
		if (lastStrike != null && lastFont == font && lastScale == scale && lastAa == aa && lastFm == fm) {
			return lastStrike;
		}
		StrikeKey key = new StrikeKey(font, scale, aa, fm);
		Strike s = strikes.get(key);
		if (s == null) {
			s = new Strike(font, scale, aa, fm);
			strikes.put(key, s);
		}
		lastFont = font;
		lastScale = scale;
		lastAa = aa;
		lastFm = fm;
		lastStrike = s;
		return s;
	}

	Glyph glyph(Strike s, int code) {
		Integer boxed = Integer.valueOf(code);
		Glyph g = s.glyphs.get(boxed);
		if (g == null) {
			g = rasterize(s, code);
			s.glyphs.put(boxed, g);
		}
		return g;
	}

	private Glyph rasterize(Strike s, int code) {
		Glyph glyph = new Glyph();
		GlyphVector gv = s.font.createGlyphVector(s.frc, new int[] { code });
		Rectangle pb = gv.getGlyphPixelBounds(0, s.frc, 0, 0);
		if (pb.width <= 0 || pb.height <= 0) {
			glyph.empty = true;
			return glyph;
		}
		int w = pb.width + PAD * 2, h = pb.height + PAD * 2;
		Page page = null;
		int[] at = null;
		for (int i = used - 1; i >= 0 && at == null; i--) {
			page = pages.get(i);
			at = page.allocate(w, h);
		}
		if (at == null) {
			page = used < pages.size() ? pages.get(used++) : addPage();
			at = page.allocate(w, h);
			if (at == null) {
				// Bigger than a page: callers draw such glyphs as outlines.
				glyph.empty = true;
				return glyph;
			}
		}
		// Clear the cell (pages are reused after a reset) then draw white glyph coverage.
		for (int y = 0; y < h; y++) {
			java.util.Arrays.fill(page.data, (at[1] + y) * PAGE_SIZE + at[0], (at[1] + y) * PAGE_SIZE + at[0] + w, 0);
		}
		Graphics2D g = page.g;
		g.setComposite(AlphaComposite.SrcOver);
		g.setColor(Color.white);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
				s.aa ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON : RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
				s.fm ? RenderingHints.VALUE_FRACTIONALMETRICS_ON : RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
				s.aa ? RenderingHints.VALUE_ANTIALIAS_ON : RenderingHints.VALUE_ANTIALIAS_OFF);
		g.setClip(at[0], at[1], w, h);
		AffineTransform tx = AffineTransform.getTranslateInstance(at[0] + PAD - pb.x, at[1] + PAD - pb.y);
		tx.scale(s.scale, s.scale);
		g.setTransform(tx);
		g.drawGlyphVector(gv, 0, 0);
		g.setTransform(new AffineTransform());
		g.setClip(null);

		// Detect colour bitmaps (emoji): monochrome glyphs are pure white.
		boolean color = false;
		for (int y = 0; y < h && !color; y++) {
			int row = (at[1] + y) * PAGE_SIZE + at[0];
			for (int x = 0; x < w; x++) {
				int p = page.data[row + x];
				if ((p >>> 24) != 0 && (p & 0xFFFFFF) != 0xFFFFFF) {
					color = true;
					break;
				}
			}
		}
		page.markDirty(at[0], at[1], w, h);
		glyph.page = page;
		glyph.offX = pb.x - PAD;
		glyph.offY = pb.y - PAD;
		glyph.w = w;
		glyph.h = h;
		glyph.u0 = at[0] / (float) PAGE_SIZE;
		glyph.v0 = at[1] / (float) PAGE_SIZE;
		glyph.u1 = (at[0] + w) / (float) PAGE_SIZE;
		glyph.v1 = (at[1] + h) / (float) PAGE_SIZE;
		glyph.color = color;
		return glyph;
	}

	/** Queues uploads for every page region touched since the last frame. */
	void flush(DrawList dl) {
		for (Page p : pages) {
			int x0, y0, x1, y1;
			if (p.full) {
				x0 = 0;
				y0 = 0;
				x1 = PAGE_SIZE;
				y1 = PAGE_SIZE;
			} else if (p.dirtyX1 > p.dirtyX0 && p.dirtyY1 > p.dirtyY0) {
				x0 = p.dirtyX0;
				y0 = p.dirtyY0;
				x1 = p.dirtyX1;
				y1 = p.dirtyY1;
			} else {
				continue;
			}
			p.full = false;
			p.dirtyX0 = p.dirtyY0 = Integer.MAX_VALUE;
			p.dirtyX1 = p.dirtyY1 = 0;
			int w = x1 - x0, h = y1 - y0;
			DrawList.Upload u = dl.addUpload(p.texture, x0, y0, w, h);
			long dst = dl.arena + u.arenaOffset;
			for (int y = 0; y < h; y++) {
				memIntBuffer(dst + (long) y * w * 4, w).put(p.data, (y0 + y) * PAGE_SIZE + x0, w);
			}
		}
	}

	/** Forces a full re-upload of every page (after the GPU textures were recreated). */
	void markAllDirty() {
		for (Page p : pages) {
			p.full = true;
		}
	}
}
