package com.jinteractive.render;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;

/**
 * JInteractive's upgraded drawing surface.
 * <p>
 * Everything a {@link Graphics2D} can do still works, so existing
 * {@code paint(Graphics2D)} code keeps running untouched. On top of that this
 * class adds float-precision primitives, per-vertex color, triangle meshes,
 * tinted images and cheap state save/restore. On the Vulkan backend these map
 * straight onto batched GPU geometry with no {@link Shape} allocation; on the
 * Java2D backend they fall back to the equivalent Graphics2D calls, so the same
 * code runs everywhere.
 * <p>
 * Get one from any {@link Graphics} with {@link #of(Graphics)}:
 *
 * <pre>
 * public void draw(Graphics2D g2d) {
 * 	JGraphics2D g = JGraphics2D.of(g2d);
 * 	g.fillRoundRect(0, 0, 120.5f, 32, 8, 8);
 * 	g.fillRectGradient(0, 40, 120, 20, Color.red, Color.red, Color.blue, Color.blue);
 * }
 * </pre>
 */
public abstract class JGraphics2D extends Graphics2D {

	/**
	 * Returns {@code g} as a JGraphics2D, wrapping plain Graphics2D instances
	 * (BufferedImage graphics, printing, Swing) in a Java2D adapter.
	 */
	public static JGraphics2D of(Graphics g) {
		if (g instanceof JGraphics2D) {
			return (JGraphics2D) g;
		}
		return new Java2DGraphics((Graphics2D) g);
	}

	/** True when drawing goes to the GPU renderer rather than Java2D. */
	public boolean isAccelerated() {
		return false;
	}

	/** Human readable backend name, e.g. {@code "vulkan"} or {@code "java2d"}. */
	public String getBackendName() {
		return "java2d";
	}

	// ------------------------------------------------------------------
	// Float precision primitives
	// ------------------------------------------------------------------

	public void fillRect(float x, float y, float w, float h) {
		fill(new Rectangle2D.Float(x, y, w, h));
	}

	public void drawRect(float x, float y, float w, float h) {
		draw(new Rectangle2D.Float(x, y, w, h));
	}

	public void fillRoundRect(float x, float y, float w, float h, float arcW, float arcH) {
		fill(new RoundRectangle2D.Float(x, y, w, h, arcW, arcH));
	}

	public void drawRoundRect(float x, float y, float w, float h, float arcW, float arcH) {
		draw(new RoundRectangle2D.Float(x, y, w, h, arcW, arcH));
	}

	public void fillOval(float x, float y, float w, float h) {
		fill(new Ellipse2D.Float(x, y, w, h));
	}

	public void drawOval(float x, float y, float w, float h) {
		draw(new Ellipse2D.Float(x, y, w, h));
	}

	public void fillCircle(float cx, float cy, float radius) {
		fillOval(cx - radius, cy - radius, radius * 2, radius * 2);
	}

	public void drawCircle(float cx, float cy, float radius) {
		drawOval(cx - radius, cy - radius, radius * 2, radius * 2);
	}

	public void drawLine(float x1, float y1, float x2, float y2) {
		draw(new Line2D.Float(x1, y1, x2, y2));
	}

	/** Draws a line of the given width (user space) without touching the current stroke. */
	public void drawLine(float x1, float y1, float x2, float y2, float width) {
		Stroke old = getStroke();
		setStroke(new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
		draw(new Line2D.Float(x1, y1, x2, y2));
		setStroke(old);
	}

	/**
	 * Draws a connected line strip through {@code nPoints} points stored as
	 * interleaved {@code x0, y0, x1, y1, ...}.
	 */
	public void drawPolyline(float[] xy, int nPoints, float width) {
		if (nPoints < 2) {
			return;
		}
		Path2D.Float path = new Path2D.Float(Path2D.WIND_NON_ZERO, nPoints);
		path.moveTo(xy[0], xy[1]);
		for (int i = 1; i < nPoints; i++) {
			path.lineTo(xy[i * 2], xy[i * 2 + 1]);
		}
		Stroke old = getStroke();
		setStroke(new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
		draw(path);
		setStroke(old);
	}

	/** Fills a polygon given as interleaved {@code x0, y0, x1, y1, ...} (non-zero winding). */
	public void fillPolygon(float[] xy, int nPoints) {
		if (nPoints < 3) {
			return;
		}
		Path2D.Float path = new Path2D.Float(Path2D.WIND_NON_ZERO, nPoints);
		path.moveTo(xy[0], xy[1]);
		for (int i = 1; i < nPoints; i++) {
			path.lineTo(xy[i * 2], xy[i * 2 + 1]);
		}
		path.closePath();
		fill(path);
	}

	public void fillTriangle(float x1, float y1, float x2, float y2, float x3, float y3) {
		fillPolygon(new float[] { x1, y1, x2, y2, x3, y3 }, 3);
	}

	// ------------------------------------------------------------------
	// Per-vertex color
	// ------------------------------------------------------------------

	/**
	 * Fills a rectangle whose four corners have their own colors, interpolated
	 * across the surface (top-left, top-right, bottom-right, bottom-left).
	 */
	public void fillRectGradient(float x, float y, float w, float h, Color topLeft, Color topRight,
			Color bottomRight, Color bottomLeft) {
		// Java2D has no bilinear paint; approximate with horizontal strips.
		int strips = Math.max(1, Math.min(64, (int) Math.ceil(Math.abs(h) / 2f)));
		Paint oldPaint = getPaint();
		for (int i = 0; i < strips; i++) {
			float t0 = i / (float) strips;
			float t1 = (i + 1) / (float) strips;
			float tm = (t0 + t1) * 0.5f;
			Color left = lerp(topLeft, bottomLeft, tm);
			Color right = lerp(topRight, bottomRight, tm);
			setPaint(new java.awt.GradientPaint(x, 0, left, x + w, 0, right));
			fill(new Rectangle2D.Float(x, y + h * t0, w, h * (t1 - t0)));
		}
		setPaint(oldPaint);
	}

	/** Two-color linear gradient fill across a rectangle. */
	public void fillLinearGradient(float x, float y, float w, float h, Color from, Color to, boolean vertical) {
		if (vertical) {
			fillRectGradient(x, y, w, h, from, from, to, to);
		} else {
			fillRectGradient(x, y, w, h, from, to, to, from);
		}
	}

	/**
	 * Draws a raw triangle list. {@code xy} holds {@code vertexCount} interleaved
	 * positions in user space and {@code argb} one packed (non-premultiplied)
	 * color per vertex. {@code vertexCount} must be a multiple of three.
	 */
	public void fillTriangles(float[] xy, int[] argb, int vertexCount) {
		Paint oldPaint = getPaint();
		for (int i = 0; i + 2 < vertexCount; i += 3) {
			int c0 = argb[i], c1 = argb[i + 1], c2 = argb[i + 2];
			setPaint(new Color(avg(c0, c1, c2, 16), avg(c0, c1, c2, 8), avg(c0, c1, c2, 0), avg(c0, c1, c2, 24)));
			Path2D.Float tri = new Path2D.Float();
			tri.moveTo(xy[i * 2], xy[i * 2 + 1]);
			tri.lineTo(xy[i * 2 + 2], xy[i * 2 + 3]);
			tri.lineTo(xy[i * 2 + 4], xy[i * 2 + 5]);
			tri.closePath();
			fill(tri);
		}
		setPaint(oldPaint);
	}

	// ------------------------------------------------------------------
	// Images
	// ------------------------------------------------------------------

	/** Draws {@code img} scaled into the given float rectangle. */
	public void drawImage(Image img, float x, float y, float w, float h) {
		int iw = img.getWidth(null), ih = img.getHeight(null);
		if (iw <= 0 || ih <= 0) {
			return;
		}
		AffineTransform at = new AffineTransform(w / iw, 0, 0, h / ih, x, y);
		drawImage(img, at, null);
	}

	/** Draws the source region {@code (sx, sy, sw, sh)} of {@code img} into the destination rectangle. */
	public void drawImage(Image img, float dx, float dy, float dw, float dh, float sx, float sy, float sw,
			float sh) {
		Shape oldClip = getClip();
		clip(new Rectangle2D.Float(Math.min(dx, dx + dw), Math.min(dy, dy + dh), Math.abs(dw), Math.abs(dh)));
		int iw = img.getWidth(null), ih = img.getHeight(null);
		if (iw > 0 && ih > 0 && sw != 0 && sh != 0) {
			float scaleX = dw / sw, scaleY = dh / sh;
			AffineTransform at = new AffineTransform(scaleX, 0, 0, scaleY, dx - sx * scaleX, dy - sy * scaleY);
			drawImage(img, at, null);
		}
		setClip(oldClip);
	}

	/**
	 * Draws {@code img} multiplied by {@code tint} (including its alpha). Handy
	 * for recoloring white icons.
	 */
	public void drawImageTinted(Image img, float x, float y, float w, float h, Color tint) {
		int iw = img.getWidth(null), ih = img.getHeight(null);
		if (iw <= 0 || ih <= 0) {
			return;
		}
		java.awt.image.BufferedImage tinted = new java.awt.image.BufferedImage(iw, ih,
				java.awt.image.BufferedImage.TYPE_INT_ARGB);
		Graphics2D tg = tinted.createGraphics();
		tg.drawImage(img, 0, 0, null);
		tg.setComposite(AlphaComposite.SrcAtop);
		tg.setColor(new Color(tint.getRed(), tint.getGreen(), tint.getBlue()));
		tg.fillRect(0, 0, iw, ih);
		tg.dispose();
		Composite old = getComposite();
		float alpha = tint.getAlpha() / 255f;
		if (alpha < 1f) {
			setAlpha(getAlpha() * alpha);
		}
		drawImage(tinted, x, y, w, h);
		setComposite(old);
	}

	/** Convenience for the interpolation hint: smooth (bilinear) or pixelated (nearest). */
	public void setImageSmoothing(boolean smooth) {
		setRenderingHint(RenderingHints.KEY_INTERPOLATION, smooth ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
				: RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
	}

	/**
	 * Tells the renderer that {@code img}'s pixels changed. The Vulkan backend
	 * detects most changes on its own; call this when writing pixels through a
	 * path it cannot observe (e.g. native code writing into the raster).
	 */
	public void invalidateImage(Image img) {
	}

	/**
	 * Draw a newly produced video or game frame. Its pixels must stay stable
	 * through submission of this frame. The next draw may reuse the storage.
	 */
	public void drawFrame(BufferedImage frame, int x, int y, int width, int height) {
		drawImage(frame, x, y, width, height, null);
	}

	// ------------------------------------------------------------------
	// State helpers
	// ------------------------------------------------------------------

	/** Sets a global opacity multiplier (SRC_OVER with the given extra alpha). */
	public void setAlpha(float alpha) {
		alpha = Math.max(0f, Math.min(1f, alpha));
		setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
	}

	/** Current extra alpha of the composite, 1 when the composite is not an AlphaComposite. */
	public float getAlpha() {
		Composite c = getComposite();
		if (c instanceof AlphaComposite) {
			return ((AlphaComposite) c).getAlpha();
		}
		return 1f;
	}

	private final ArrayDeque<Object[]> stateStack = new ArrayDeque<Object[]>();

	/** Saves transform, clip, paint, stroke, font, composite and hints. Pair with {@link #popState()}. */
	public void pushState() {
		stateStack.push(new Object[] { getTransform(), getClip(), getPaint(), getStroke(), getFont(), getComposite(),
				getRenderingHints().clone(), getColor() });
	}

	/** Restores the state saved by the matching {@link #pushState()}. */
	public void popState() {
		Object[] s = stateStack.poll();
		if (s == null) {
			return;
		}
		setTransform((AffineTransform) s[0]);
		setClip((Shape) s[1]);
		setPaint((Paint) s[2]);
		setStroke((Stroke) s[3]);
		setFont((Font) s[4]);
		setComposite((Composite) s[5]);
		setRenderingHints((java.util.Map<?, ?>) s[6]);
		if (s[2] instanceof Color) {
			setColor((Color) s[7]);
		}
	}

	// ------------------------------------------------------------------

	private static Color lerp(Color a, Color b, float t) {
		return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
				Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
				Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t),
				Math.round(a.getAlpha() + (b.getAlpha() - a.getAlpha()) * t));
	}

	private static int avg(int a, int b, int c, int shift) {
		return (((a >>> shift) & 0xFF) + ((b >>> shift) & 0xFF) + ((c >>> shift) & 0xFF)) / 3;
	}
}
