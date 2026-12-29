package com.jinteractive.render.vulkan;

import static com.jinteractive.render.vulkan.VulkanRenderer.*;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.GraphicsConfiguration;
import java.awt.Image;
import java.awt.LinearGradientPaint;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.TexturePaint;
import java.awt.Transparency;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.NoninvertibleTransformException;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.BufferedImageOp;
import java.awt.image.ColorModel;
import java.awt.image.ImageObserver;
import java.awt.image.RenderedImage;
import java.awt.image.WritableRaster;
import java.awt.image.renderable.RenderableImage;
import java.text.AttributedCharacterIterator;
import java.util.Hashtable;
import java.util.Map;

import com.jinteractive.render.JGraphics2D;

/**
 * Graphics2D implementation that records into a Vulkan draw list.
 * <p>
 * Semantics follow Java2D closely (transforms, clips, composites, strokes,
 * text metrics, image change tracking) so existing paint code renders the same,
 * while the work becomes batched GPU triangles. Shapes are drawn with a white
 * texel from the glyph atlas so flat geometry and text share one batch;
 * non-convex fills and shape clips use the stencil buffer, and edges are
 * antialiased by MSAA.
 */
public final class VulkanGraphics2D extends JGraphics2D {

	private static final double FLATNESS = 0.2;
	private static final BasicStroke DEFAULT_STROKE = new BasicStroke();
	private static final Composite DEFAULT_COMPOSITE = AlphaComposite.SrcOver;

	private final FrameRecorder rec;
	private final DrawList dl;

	// ---- transform (device = framebuffer pixels)
	private AffineTransform transform;
	private double m00, m10, m01, m11, m02, m12;
	/** 0: translate + unit scale, 1: axis aligned scale, 2: general. */
	private int txKind;

	// ---- state
	private Color color = Color.white;
	private Paint paint = Color.white;
	private Color background;
	private Composite composite = DEFAULT_COMPOSITE;
	private Stroke stroke = DEFAULT_STROKE;
	private Font font;
	private final RenderingHints hints;
	private boolean aaShapes;
	private boolean aaText;
	private boolean fractional;
	private boolean smoothImages;
	private boolean strokePure;
	private boolean xorMode;

	// ---- composite
	private int blend = BLEND_SRC_OVER;
	private float extraAlpha = 1f;
	private boolean skipAll;

	// ---- clip (device space)
	private Shape devClip;
	private boolean clipIsShape;
	private long clipId;
	private int scX, scY, scW, scH;

	// ---- paint mapping
	private static final int PAINT_SOLID = 0, PAINT_TEXTURE = 1, PAINT_FALLBACK = 2;
	private int paintKind;
	private boolean paintDirty = true;
	private int solidRgba;
	private int paintVertexRgba;
	private boolean paintOpaque = true;
	private Paint mappedPaint;
	private TextureRef paintTexture;
	private Object paintImage;
	private int paintSampler;
	private int paintTexFlags;
	private double pu0, pu1, pu2, pv0, pv1, pv2;

	private FontRenderContext frc;
	private boolean disposed;

	VulkanGraphics2D(FrameRecorder rec, double scale, int logicalW, int logicalH, Color bg, Color fg, Font font) {
		this.rec = rec;
		this.dl = rec.dl;
		this.transform = AffineTransform.getScaleInstance(scale, scale);
		this.background = bg;
		this.font = font != null ? font : new Font(Font.DIALOG, Font.PLAIN, 12);
		this.hints = new RenderingHints(null);
		if (fg != null) {
			color = fg;
			paint = fg;
		}
		updateTx();
		updateHints();
		// Swing hands paint code a graphics clipped to the component.
		setClip(new Rectangle(0, 0, logicalW, logicalH));
	}

	private VulkanGraphics2D(VulkanGraphics2D o) {
		rec = o.rec;
		dl = o.dl;
		transform = new AffineTransform(o.transform);
		color = o.color;
		paint = o.paint;
		background = o.background;
		composite = o.composite;
		stroke = o.stroke;
		font = o.font;
		hints = (RenderingHints) o.hints.clone();
		xorMode = o.xorMode;
		devClip = o.devClip;
		clipIsShape = o.clipIsShape;
		clipId = o.clipId;
		scX = o.scX;
		scY = o.scY;
		scW = o.scW;
		scH = o.scH;
		updateTx();
		updateHints();
		applyComposite();
	}

	@Override
	public boolean isAccelerated() {
		return true;
	}

	@Override
	public String getBackendName() {
		return "vulkan";
	}

	// ==================================================================
	// Transform
	// ==================================================================

	private void updateTx() {
		m00 = transform.getScaleX();
		m10 = transform.getShearY();
		m01 = transform.getShearX();
		m11 = transform.getScaleY();
		m02 = transform.getTranslateX();
		m12 = transform.getTranslateY();
		if (m01 == 0 && m10 == 0) {
			txKind = (m00 == 1 && m11 == 1) ? 0 : 1;
		} else {
			txKind = 2;
		}
		paintDirty = true;
		frc = null;
	}

	/** Approximate device pixels per user unit (for stroke widths and tolerances). */
	private double txScale() {
		double det = Math.abs(m00 * m11 - m01 * m10);
		return Math.sqrt(det);
	}

	@Override
	public void translate(int x, int y) {
		translate((double) x, (double) y);
	}

	@Override
	public void translate(double tx, double ty) {
		transform.translate(tx, ty);
		updateTx();
	}

	@Override
	public void rotate(double theta) {
		transform.rotate(theta);
		updateTx();
	}

	@Override
	public void rotate(double theta, double x, double y) {
		transform.rotate(theta, x, y);
		updateTx();
	}

	@Override
	public void scale(double sx, double sy) {
		transform.scale(sx, sy);
		updateTx();
	}

	@Override
	public void shear(double shx, double shy) {
		transform.shear(shx, shy);
		updateTx();
	}

	@Override
	public void transform(AffineTransform tx) {
		transform.concatenate(tx);
		updateTx();
	}

	@Override
	public void setTransform(AffineTransform tx) {
		transform = new AffineTransform(tx);
		updateTx();
	}

	@Override
	public AffineTransform getTransform() {
		return new AffineTransform(transform);
	}

	// ==================================================================
	// Simple state
	// ==================================================================

	@Override
	public Graphics create() {
		return new VulkanGraphics2D(this);
	}

	@Override
	public void dispose() {
		disposed = true;
	}

	@Override
	public GraphicsConfiguration getDeviceConfiguration() {
		return rec.configuration();
	}

	@Override
	public Color getColor() {
		return color;
	}

	@Override
	public void setColor(Color c) {
		if (c == null) {
			return;
		}
		color = c;
		paint = c;
		paintDirty = true;
	}

	@Override
	public void setPaint(Paint p) {
		if (p == null) {
			return;
		}
		if (p instanceof Color) {
			setColor((Color) p);
			return;
		}
		paint = p;
		paintDirty = true;
	}

	@Override
	public Paint getPaint() {
		return paint;
	}

	@Override
	public void setPaintMode() {
		xorMode = false;
	}

	@Override
	public void setXORMode(Color c1) {
		// Not representable with fixed function blending; painted normally.
		xorMode = c1 != null;
	}

	@Override
	public Font getFont() {
		return font;
	}

	@Override
	public void setFont(Font f) {
		if (f != null) {
			font = f;
		}
	}

	@Override
	public void setBackground(Color c) {
		background = c;
	}

	@Override
	public Color getBackground() {
		return background;
	}

	@Override
	public void setStroke(Stroke s) {
		if (s != null) {
			stroke = s;
		}
	}

	@Override
	public Stroke getStroke() {
		return stroke;
	}

	@Override
	public void setComposite(Composite comp) {
		if (comp == null) {
			throw new IllegalArgumentException("null Composite");
		}
		composite = comp;
		applyComposite();
	}

	@Override
	public Composite getComposite() {
		return composite;
	}

	private void applyComposite() {
		skipAll = false;
		extraAlpha = 1f;
		blend = BLEND_SRC_OVER;
		if (composite instanceof AlphaComposite) {
			AlphaComposite ac = (AlphaComposite) composite;
			extraAlpha = ac.getAlpha();
			switch (ac.getRule()) {
			case AlphaComposite.SRC:
			case AlphaComposite.SRC_IN:
				blend = BLEND_SRC;
				break;
			case AlphaComposite.CLEAR:
				blend = BLEND_CLEAR;
				break;
			case AlphaComposite.DST:
				skipAll = true;
				break;
			default:
				blend = BLEND_SRC_OVER;
			}
		}
		paintDirty = true;
	}

	@Override
	public void setRenderingHint(RenderingHints.Key key, Object value) {
		if (key == null) {
			return;
		}
		if (value == null) {
			hints.remove(key);
		} else {
			hints.put(key, value);
		}
		updateHints();
	}

	@Override
	public Object getRenderingHint(RenderingHints.Key key) {
		return hints.get(key);
	}

	@Override
	public void setRenderingHints(Map<?, ?> m) {
		hints.clear();
		if (m != null) {
			hints.putAll(m);
		}
		updateHints();
	}

	@Override
	public void addRenderingHints(Map<?, ?> m) {
		if (m != null) {
			hints.putAll(m);
		}
		updateHints();
	}

	@Override
	public RenderingHints getRenderingHints() {
		return (RenderingHints) hints.clone();
	}

	private void updateHints() {
		aaShapes = hints.get(RenderingHints.KEY_ANTIALIASING) == RenderingHints.VALUE_ANTIALIAS_ON;
		Object ta = hints.get(RenderingHints.KEY_TEXT_ANTIALIASING);
		if (ta == null || ta == RenderingHints.VALUE_TEXT_ANTIALIAS_DEFAULT) {
			aaText = aaShapes;
		} else {
			aaText = ta != RenderingHints.VALUE_TEXT_ANTIALIAS_OFF;
		}
		fractional = hints.get(RenderingHints.KEY_FRACTIONALMETRICS) == RenderingHints.VALUE_FRACTIONALMETRICS_ON;
		Object interp = hints.get(RenderingHints.KEY_INTERPOLATION);
		smoothImages = interp == RenderingHints.VALUE_INTERPOLATION_BILINEAR
				|| interp == RenderingHints.VALUE_INTERPOLATION_BICUBIC;
		strokePure = hints.get(RenderingHints.KEY_STROKE_CONTROL) == RenderingHints.VALUE_STROKE_PURE;
		frc = null;
		paintDirty = true;
	}

	private Object textAaValue() {
		return aaText ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON : RenderingHints.VALUE_TEXT_ANTIALIAS_OFF;
	}

	private Object fmValue() {
		return fractional ? RenderingHints.VALUE_FRACTIONALMETRICS_ON : RenderingHints.VALUE_FRACTIONALMETRICS_OFF;
	}

	@Override
	public FontRenderContext getFontRenderContext() {
		if (frc == null) {
			frc = new FontRenderContext(new AffineTransform(m00, m10, m01, m11, 0, 0), textAaValue(), fmValue());
		}
		return frc;
	}

	@Override
	public FontMetrics getFontMetrics() {
		return getFontMetrics(font);
	}

	@Override
	public FontMetrics getFontMetrics(Font f) {
		return rec.metrics(f, new AffineTransform(m00, m10, m01, m11, 0, 0), textAaValue(), fmValue());
	}

	// ==================================================================
	// Clip
	// ==================================================================

	@Override
	public void setClip(Shape s) {
		devClip = s == null ? null : toDevice(s);
		updateClip();
	}

	@Override
	public void setClip(int x, int y, int w, int h) {
		setClip(new Rectangle(x, y, w, h));
	}

	@Override
	public void clip(Shape s) {
		if (s == null) {
			setClip(null);
			return;
		}
		Shape d = toDevice(s);
		if (devClip == null) {
			devClip = d;
		} else if (devClip instanceof Rectangle2D && d instanceof Rectangle2D) {
			Rectangle2D r = new Rectangle2D.Double();
			Rectangle2D.intersect((Rectangle2D) devClip, (Rectangle2D) d, r);
			if (r.getWidth() < 0 || r.getHeight() < 0) {
				r.setRect(r.getX(), r.getY(), 0, 0);
			}
			devClip = r;
		} else {
			Area a = new Area(devClip);
			a.intersect(new Area(d));
			devClip = a.isRectangular() ? a.getBounds2D() : a;
		}
		updateClip();
	}

	@Override
	public void clipRect(int x, int y, int w, int h) {
		clip(new Rectangle(x, y, w, h));
	}

	@Override
	public Shape getClip() {
		if (devClip == null) {
			return null;
		}
		if (devClip instanceof Rectangle2D && txKind <= 1) {
			Rectangle2D r = (Rectangle2D) devClip;
			double x0 = (r.getMinX() - m02) / m00, x1 = (r.getMaxX() - m02) / m00;
			double y0 = (r.getMinY() - m12) / m11, y1 = (r.getMaxY() - m12) / m11;
			double x = Math.min(x0, x1), y = Math.min(y0, y1), w = Math.abs(x1 - x0), h = Math.abs(y1 - y0);
			if (isInt(x) && isInt(y) && isInt(w) && isInt(h)) {
				return new Rectangle((int) Math.round(x), (int) Math.round(y), (int) Math.round(w),
						(int) Math.round(h));
			}
			return new Rectangle2D.Double(x, y, w, h);
		}
		try {
			return transform.createInverse().createTransformedShape(devClip);
		} catch (NoninvertibleTransformException e) {
			return null;
		}
	}

	private static boolean isInt(double v) {
		return Math.abs(v - Math.rint(v)) < 1e-6;
	}

	@Override
	public Rectangle getClipBounds() {
		Shape c = getClip();
		return c == null ? null : c.getBounds();
	}

	@Override
	public Rectangle getClipBounds(Rectangle r) {
		Rectangle b = getClipBounds();
		if (b == null) {
			return r;
		}
		if (r == null) {
			return b;
		}
		r.setBounds(b);
		return r;
	}

	@Override
	public boolean hitClip(int x, int y, int w, int h) {
		if (devClip == null) {
			return true;
		}
		Shape d = toDevice(new Rectangle(x, y, w, h));
		return devClip.intersects(d.getBounds2D());
	}

	/** Transforms a user-space shape into device space, keeping rectangles rectangular when possible. */
	private Shape toDevice(Shape s) {
		if (txKind <= 1) {
			if (s instanceof Rectangle2D) {
				Rectangle2D r = (Rectangle2D) s;
				double x0 = r.getMinX() * m00 + m02, x1 = r.getMaxX() * m00 + m02;
				double y0 = r.getMinY() * m11 + m12, y1 = r.getMaxY() * m11 + m12;
				return new Rectangle2D.Double(Math.min(x0, x1), Math.min(y0, y1), Math.abs(x1 - x0),
						Math.abs(y1 - y0));
			}
			if (s instanceof Area && ((Area) s).isRectangular()) {
				return toDevice(((Area) s).getBounds2D());
			}
		}
		return new Path2D.Double(s, transform);
	}

	private void updateClip() {
		double x0, y0, x1, y1;
		if (devClip == null) {
			x0 = 0;
			y0 = 0;
			x1 = dl.fbWidth;
			y1 = dl.fbHeight;
			clipIsShape = false;
		} else {
			Rectangle2D b = devClip.getBounds2D();
			x0 = b.getMinX();
			y0 = b.getMinY();
			x1 = b.getMaxX();
			y1 = b.getMaxY();
			clipIsShape = !(devClip instanceof Rectangle2D);
		}
		// Pixel centres inside the clip are drawn, like Java2D's rectangle clips.
		int ix0 = clampInt(Math.ceil(x0 - 0.5), 0, dl.fbWidth);
		int iy0 = clampInt(Math.ceil(y0 - 0.5), 0, dl.fbHeight);
		int ix1 = clampInt(Math.ceil(x1 - 0.5), 0, dl.fbWidth);
		int iy1 = clampInt(Math.ceil(y1 - 0.5), 0, dl.fbHeight);
		if (clipIsShape) {
			// Stencil edges are antialiased; give the scissor one pixel of slack.
			ix0 = clampInt(Math.floor(x0), 0, dl.fbWidth);
			iy0 = clampInt(Math.floor(y0), 0, dl.fbHeight);
			ix1 = clampInt(Math.ceil(x1), 0, dl.fbWidth);
			iy1 = clampInt(Math.ceil(y1), 0, dl.fbHeight);
			clipId = ++rec.clipIdCounter;
		}
		scX = ix0;
		scY = iy0;
		scW = Math.max(0, ix1 - ix0);
		scH = Math.max(0, iy1 - iy0);
	}

	private static int clampInt(double v, int lo, int hi) {
		if (v < lo) {
			return lo;
		}
		if (v > hi) {
			return hi;
		}
		return (int) v;
	}

	/** Writes the current shape clip into stencil bit 7 if it is not already there. */
	private void ensureClipMask() {
		if (!clipIsShape || rec.activeClipId == clipId) {
			return;
		}
		// Clear bit 7 wherever the previous mask could have set it, and inside the new one.
		int ux0 = scX, uy0 = scY, ux1 = scX + scW, uy1 = scY + scH;
		if (rec.activeClipW > 0 && rec.activeClipH > 0) {
			ux0 = Math.min(ux0, rec.activeClipX);
			uy0 = Math.min(uy0, rec.activeClipY);
			ux1 = Math.max(ux1, rec.activeClipX + rec.activeClipW);
			uy1 = Math.max(uy1, rec.activeClipY + rec.activeClipH);
		}
		TextureRef white = rec.glyphs.whiteTexture();
		dl.state(key(BLEND_SRC_OVER, S_CLIP_RESET), white, SAMPLER_LINEAR_CLAMP, 0, ux0, uy0, ux1 - ux0, uy1 - uy0, 0,
				0, 0xFF);
		rawRect(ux0, uy0, ux1, uy1);
		PathData p = rec.clipPath;
		p.load(devClip, null, FLATNESS);
		dl.state(key(BLEND_SRC_OVER, p.windingRule == Path2D.WIND_EVEN_ODD ? S_FILL_EVENODD : S_FILL_NONZERO), white,
				SAMPLER_LINEAR_CLAMP, 0, scX, scY, scW, scH, 0, 0xFF, 0x7F);
		emitFans(p);
		dl.state(key(BLEND_SRC_OVER, S_CLIP_SET), white, SAMPLER_LINEAR_CLAMP, 0, scX, scY, scW, scH, 0x80, 0x7F,
				0xFF);
		rawRect(scX, scY, scX + scW, scY + scH);
		rec.activeClipId = clipId;
		rec.activeClipX = scX;
		rec.activeClipY = scY;
		rec.activeClipW = scW;
		rec.activeClipH = scH;
	}

	private boolean clipEmpty() {
		return scW <= 0 || scH <= 0 || skipAll || disposed;
	}

	// ==================================================================
	// Paint mapping
	// ==================================================================

	private static int premul(int argb, float extra) {
		int a = (int) (((argb >>> 24) & 0xFF) * extra + 0.5f);
		if (a <= 0) {
			return 0;
		}
		int r = ((argb >>> 16) & 0xFF) * a / 255;
		int g = ((argb >>> 8) & 0xFF) * a / 255;
		int b = (argb & 0xFF) * a / 255;
		// memory order R, G, B, A
		return r | g << 8 | b << 16 | a << 24;
	}

	private static int whiteRgba(float extra) {
		int a = Math.max(0, Math.min(255, (int) (extra * 255 + 0.5f)));
		return a | a << 8 | a << 16 | a << 24;
	}

	private void updatePaint() {
		if (!paintDirty) {
			return;
		}
		paintDirty = false;
		mappedPaint = paint;
		paintTexture = null;
		paintImage = null;
		paintTexFlags = 0;
		if (blend == BLEND_CLEAR) {
			paintKind = PAINT_SOLID;
			solidRgba = 0;
			paintOpaque = true;
			return;
		}
		if (paint instanceof Color) {
			paintKind = PAINT_SOLID;
			int argb = ((Color) paint).getRGB();
			solidRgba = premul(argb, extraAlpha);
			paintOpaque = (argb >>> 24) == 0xFF && extraAlpha >= 1f;
			return;
		}
		paintVertexRgba = whiteRgba(extraAlpha);
		paintOpaque = paint.getTransparency() == Transparency.OPAQUE && extraAlpha >= 1f;
		AffineTransform inv;
		try {
			inv = transform.createInverse();
		} catch (NoninvertibleTransformException e) {
			paintKind = PAINT_SOLID;
			solidRgba = 0;
			return;
		}
		if (paint instanceof GradientPaint) {
			GradientPaint gp = (GradientPaint) paint;
			paintImage = rec.gradient(new float[] { 0f, 1f }, new Color[] { gp.getColor1(), gp.getColor2() });
			linearMapping(inv, gp.getPoint1(), gp.getPoint2(), !gp.isCyclic());
			paintSampler = gp.isCyclic() ? SAMPLER_LINEAR_MIRROR : SAMPLER_LINEAR_CLAMP;
			paintKind = PAINT_TEXTURE;
		} else if (paint instanceof LinearGradientPaint) {
			LinearGradientPaint lp = (LinearGradientPaint) paint;
			paintImage = rec.gradient(lp.getFractions(), lp.getColors());
			AffineTransform g = lp.getTransform();
			AffineTransform full = inv;
			try {
				full = g.createInverse();
				full.concatenate(inv);
			} catch (NoninvertibleTransformException e) {
				// use user space
			}
			MultipleGradientPaint.CycleMethod cm = lp.getCycleMethod();
			linearMapping(full, lp.getStartPoint(), lp.getEndPoint(), cm == MultipleGradientPaint.CycleMethod.NO_CYCLE);
			paintSampler = cm == MultipleGradientPaint.CycleMethod.REFLECT ? SAMPLER_LINEAR_MIRROR
					: cm == MultipleGradientPaint.CycleMethod.REPEAT ? SAMPLER_LINEAR_REPEAT : SAMPLER_LINEAR_CLAMP;
			paintKind = PAINT_TEXTURE;
		} else if (paint instanceof TexturePaint) {
			TexturePaint tp = (TexturePaint) paint;
			Rectangle2D a = tp.getAnchorRect();
			paintImage = tp.getImage();
			// u = (ux - ax) / aw where ux is the inverse-transformed device position
			double aw = a.getWidth() == 0 ? 1 : a.getWidth(), ah = a.getHeight() == 0 ? 1 : a.getHeight();
			pu0 = inv.getScaleX() / aw;
			pu1 = inv.getShearX() / aw;
			pu2 = (inv.getTranslateX() - a.getX()) / aw;
			pv0 = inv.getShearY() / ah;
			pv1 = inv.getScaleY() / ah;
			pv2 = (inv.getTranslateY() - a.getY()) / ah;
			paintSampler = smoothImages ? SAMPLER_LINEAR_REPEAT : SAMPLER_NEAREST_REPEAT;
			paintKind = PAINT_TEXTURE;
		} else {
			paintKind = PAINT_FALLBACK;
		}
	}

	/** Sets up u = position along p1→p2 (0..1), v = centre row. */
	private void linearMapping(AffineTransform deviceToGradient, Point2D p1, Point2D p2, boolean clamp) {
		double dx = p2.getX() - p1.getX(), dy = p2.getY() - p1.getY();
		double len2 = dx * dx + dy * dy;
		if (len2 == 0) {
			len2 = 1e-12;
		}
		double a = deviceToGradient.getScaleX(), b = deviceToGradient.getShearX(), c = deviceToGradient.getTranslateX();
		double d = deviceToGradient.getShearY(), e = deviceToGradient.getScaleY(), f = deviceToGradient.getTranslateY();
		// t = ((ux - p1x) dx + (uy - p1y) dy) / len2 with ux = aX + bY + c, uy = dX + eY + f
		double t0 = (a * dx + d * dy) / len2;
		double t1 = (b * dx + e * dy) / len2;
		double t2 = ((c - p1.getX()) * dx + (f - p1.getY()) * dy) / len2;
		if (clamp) {
			// Map 0..1 onto texel centres so the end colours are exact.
			double n = FrameRecorder.GRADIENT_SIZE;
			double s = (n - 1) / n, o = 0.5 / n;
			t0 *= s;
			t1 *= s;
			t2 = t2 * s + o;
		}
		pu0 = t0;
		pu1 = t1;
		pu2 = t2;
		pv0 = 0;
		pv1 = 0;
		pv2 = 0.5;
	}

	/** Resolves the paint texture for this frame; false if nothing can be drawn. */
	private boolean resolvePaintTexture() {
		if (paintKind != PAINT_TEXTURE) {
			return true;
		}
		if (paintTexture == null || paintTexture.released) {
			if (paintImage instanceof Image) {
				paintTexture = rec.textures.get((Image) paintImage, null);
			}
			if (paintTexture == null) {
				return false;
			}
			paintTexFlags = paintTexture.premultiplied ? 1 : 0;
		}
		return true;
	}

	/** Puts one shape vertex at device position (x, y) with the current paint. */
	private void pv(long addr, float x, float y) {
		if (paintKind == PAINT_SOLID) {
			DrawList.put(addr, x, y, rec.glyphs.whiteU, rec.glyphs.whiteV, solidRgba);
		} else {
			DrawList.put(addr, x, y, (float) (pu0 * x + pu1 * y + pu2), (float) (pv0 * x + pv1 * y + pv2),
					paintVertexRgba);
		}
	}

	/** Like {@link #pv} with the colour scaled by {@code a} (0..1), for feathered edges. */
	private void pvA(long addr, float x, float y, float a) {
		int c = paintKind == PAINT_SOLID ? solidRgba : paintVertexRgba;
		if (a < 1f) {
			int ca = (int) (((c >>> 24) & 0xFF) * a + 0.5f);
			int cr = (int) ((c & 0xFF) * a + 0.5f);
			int cg = (int) (((c >>> 8) & 0xFF) * a + 0.5f);
			int cb = (int) (((c >>> 16) & 0xFF) * a + 0.5f);
			c = cr | cg << 8 | cb << 16 | ca << 24;
		}
		if (paintKind == PAINT_SOLID) {
			DrawList.put(addr, x, y, rec.glyphs.whiteU, rec.glyphs.whiteV, c);
		} else {
			DrawList.put(addr, x, y, (float) (pu0 * x + pu1 * y + pu2), (float) (pv0 * x + pv1 * y + pv2), c);
		}
	}

	private void paintState(int stencilMode) {
		TextureRef tex;
		int sampler, flags;
		if (paintKind == PAINT_TEXTURE) {
			tex = paintTexture;
			sampler = paintSampler;
			flags = paintTexFlags;
		} else {
			tex = rec.glyphs.whiteTexture();
			sampler = SAMPLER_LINEAR_CLAMP;
			flags = 0;
		}
		stencilState(stencilMode, tex, sampler, flags);
	}

	private void stencilState(int stencilMode, TextureRef tex, int sampler, int flags) {
		int ref = 0, cmp = 0, write = 0;
		switch (stencilMode) {
		case S_CLIP_TEST:
			ref = 0x80;
			cmp = 0x80;
			break;
		case S_COVER:
			cmp = 0x7F;
			write = 0x7F;
			break;
		case S_COVER_CLIP:
			ref = 0x80;
			cmp = 0xFF;
			write = 0x7F;
			break;
		case S_FILL_NONZERO:
		case S_FILL_EVENODD:
			cmp = 0xFF;
			write = 0x7F;
			break;
		case S_FILL_UNION:
			ref = 1;
			cmp = 0xFF;
			write = 0x7F;
			break;
		default:
			break;
		}
		dl.state(key(blend, stencilMode), tex, sampler, flags, scX, scY, scW, scH, ref, cmp, write);
	}

	/** Prepares a colour draw with the current paint; returns false if nothing would show. */
	private boolean beginPaint() {
		if (clipEmpty()) {
			return false;
		}
		updatePaint();
		if (paintKind == PAINT_SOLID && solidRgba == 0 && blend == BLEND_SRC_OVER) {
			return false;
		}
		if (!resolvePaintTexture()) {
			return false;
		}
		ensureClipMask();
		paintState(clipIsShape ? S_CLIP_TEST : S_NONE);
		return true;
	}

	// ==================================================================
	// Vertex helpers
	// ==================================================================

	private float tx(double x, double y) {
		return (float) (m00 * x + m01 * y + m02);
	}

	private float ty(double x, double y) {
		return (float) (m10 * x + m11 * y + m12);
	}

	/** Two triangles with the current paint. Corners in order around the quad. */
	private void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3) {
		long a = dl.reserve(6);
		pv(a, x0, y0);
		pv(a + 20, x1, y1);
		pv(a + 40, x2, y2);
		pv(a + 60, x0, y0);
		pv(a + 80, x2, y2);
		pv(a + 100, x3, y3);
	}

	private void rect(float x0, float y0, float x1, float y1) {
		quad(x0, y0, x1, y0, x1, y1, x0, y1);
	}

	private void tri(float x0, float y0, float x1, float y1, float x2, float y2) {
		long a = dl.reserve(3);
		pv(a, x0, y0);
		pv(a + 20, x1, y1);
		pv(a + 40, x2, y2);
	}

	/** Untextured rectangle for stencil-only passes. */
	private void rawRect(float x0, float y0, float x1, float y1) {
		long a = dl.reserve(6);
		float u = rec.glyphs.whiteU, v = rec.glyphs.whiteV;
		DrawList.put(a, x0, y0, u, v, -1);
		DrawList.put(a + 20, x1, y0, u, v, -1);
		DrawList.put(a + 40, x1, y1, u, v, -1);
		DrawList.put(a + 60, x0, y0, u, v, -1);
		DrawList.put(a + 80, x1, y1, u, v, -1);
		DrawList.put(a + 100, x0, y1, u, v, -1);
	}

	/** Triangle fans of every subpath (convex fill, or stencil winding pass). */
	private void emitFans(PathData p) {
		for (int sp = 0; sp < p.subpaths; sp++) {
			int n = p.count[sp];
			if (n < 3) {
				continue;
			}
			int s = p.start[sp];
			long a = dl.reserve((n - 2) * 3);
			float x0 = p.xy[s * 2], y0 = p.xy[s * 2 + 1];
			for (int i = 1; i < n - 1; i++) {
				int b = (s + i) * 2;
				pv(a, x0, y0);
				pv(a + 20, p.xy[b], p.xy[b + 1]);
				pv(a + 40, p.xy[b + 2], p.xy[b + 3]);
				a += 60;
			}
		}
	}

	private static float snap(double e) {
		return (float) Math.ceil(e - 0.5);
	}

	// ==================================================================
	// Fills
	// ==================================================================

	@Override
	public void fillRect(int x, int y, int w, int h) {
		if (w <= 0 || h <= 0) {
			return;
		}
		fillRectUser(x, y, w, h);
	}

	@Override
	public void fillRect(float x, float y, float w, float h) {
		if (w <= 0 || h <= 0) {
			return;
		}
		fillRectUser(x, y, w, h);
	}

	@Override
	public void clearRect(int x, int y, int w, int h) {
		Composite oc = composite;
		Paint op = paint;
		Color occ = color;
		setComposite(AlphaComposite.Src);
		setColor(background == null ? Color.black : background);
		fillRect(x, y, w, h);
		setComposite(oc);
		color = occ;
		paint = op;
		paintDirty = true;
	}

	private void fillRectUser(double x, double y, double w, double h) {
		updatePaint();
		if (paintKind == PAINT_FALLBACK) {
			fallbackFill(new Rectangle2D.Double(x, y, w, h));
			return;
		}
		if (txKind <= 1) {
			double ax = x * m00 + m02, bx = (x + w) * m00 + m02;
			double ay = y * m11 + m12, by = (y + h) * m11 + m12;
			double x0 = Math.min(ax, bx), x1 = Math.max(ax, bx), y0 = Math.min(ay, by), y1 = Math.max(ay, by);
			float fx0, fy0, fx1, fy1;
			if (!aaShapes) {
				fx0 = snap(x0);
				fx1 = snap(x1);
				fy0 = snap(y0);
				fy1 = snap(y1);
				if (fx1 <= fx0 || fy1 <= fy0) {
					return;
				}
			} else {
				fx0 = (float) x0;
				fx1 = (float) x1;
				fy0 = (float) y0;
				fy1 = (float) y1;
			}
			if (fx1 <= scX && fx0 <= scX || fy1 <= scY && fy0 <= scY || fx0 >= scX + scW || fy0 >= scY + scH) {
				return;
			}
			if (!beginPaint()) {
				return;
			}
			rect(fx0, fy0, fx1, fy1);
		} else {
			if (!beginPaint()) {
				return;
			}
			quad(tx(x, y), ty(x, y), tx(x + w, y), ty(x + w, y), tx(x + w, y + h), ty(x + w, y + h), tx(x, y + h),
					ty(x, y + h));
		}
	}

	@Override
	public void fill(Shape s) {
		if (s instanceof Rectangle2D) {
			Rectangle2D r = (Rectangle2D) s;
			if (r.getWidth() > 0 && r.getHeight() > 0) {
				fillRectUser(r.getX(), r.getY(), r.getWidth(), r.getHeight());
			}
			return;
		}
		if (s instanceof RoundRectangle2D) {
			RoundRectangle2D r = (RoundRectangle2D) s;
			fillRoundRectUser(r.getX(), r.getY(), r.getWidth(), r.getHeight(), r.getArcWidth(), r.getArcHeight());
			return;
		}
		if (s instanceof Ellipse2D) {
			Ellipse2D e = (Ellipse2D) s;
			fillOvalUser(e.getX(), e.getY(), e.getWidth(), e.getHeight());
			return;
		}
		fillShape(s);
	}

	private void fillShape(Shape s) {
		if (clipEmpty()) {
			return;
		}
		updatePaint();
		if (paintKind == PAINT_FALLBACK) {
			fallbackFill(s);
			return;
		}
		PathData p = rec.path;
		p.load(s, transform, FLATNESS);
		fillPath(p);
	}

	/** Fills a device-space path with the current paint. */
	private void fillPath(PathData p) {
		if (p.isEmpty()) {
			return;
		}
		if (p.maxX < scX || p.maxY < scY || p.minX > scX + scW || p.minY > scY + scH) {
			return;
		}
		if (p.isConvex()) {
			if (!beginPaint()) {
				return;
			}
			emitFans(p);
			return;
		}
		stencilCover(p, p.windingRule == Path2D.WIND_EVEN_ODD ? S_FILL_EVENODD : S_FILL_NONZERO, true);
	}

	/**
	 * Stencil-then-cover: write winding counts with fans (or arbitrary
	 * triangles already in {@code p} when {@code fans} is false), then paint the
	 * covered pixels once while resetting the stencil.
	 */
	private void stencilCover(PathData p, int fillMode, boolean fans) {
		if (clipEmpty()) {
			return;
		}
		updatePaint();
		if (paintKind == PAINT_SOLID && solidRgba == 0 && blend == BLEND_SRC_OVER) {
			return;
		}
		if (!resolvePaintTexture()) {
			return;
		}
		ensureClipMask();
		stencilState(fillMode, rec.glyphs.whiteTexture(), SAMPLER_LINEAR_CLAMP, 0);
		emitFans(p);
		paintState(clipIsShape ? S_COVER_CLIP : S_COVER);
		rect((float) Math.floor(p.minX) - 1, (float) Math.floor(p.minY) - 1, (float) Math.ceil(p.maxX) + 1,
				(float) Math.ceil(p.maxY) + 1);
	}

	@Override
	public void fillRoundRect(int x, int y, int w, int h, int arcW, int arcH) {
		fillRoundRectUser(x, y, w, h, arcW, arcH);
	}

	@Override
	public void fillRoundRect(float x, float y, float w, float h, float arcW, float arcH) {
		fillRoundRectUser(x, y, w, h, arcW, arcH);
	}

	private void fillRoundRectUser(double x, double y, double w, double h, double arcW, double arcH) {
		if (w <= 0 || h <= 0) {
			return;
		}
		updatePaint();
		if (paintKind == PAINT_FALLBACK) {
			fallbackFill(new RoundRectangle2D.Double(x, y, w, h, arcW, arcH));
			return;
		}
		PathData p = rec.path;
		roundRectPath(p, x, y, w, h, arcW, arcH);
		if (!p.isEmpty() && beginPaint()) {
			emitFans(p);
		}
	}

	@Override
	public void fillOval(int x, int y, int w, int h) {
		fillOvalUser(x, y, w, h);
	}

	@Override
	public void fillOval(float x, float y, float w, float h) {
		fillOvalUser(x, y, w, h);
	}

	@Override
	public void fillCircle(float cx, float cy, float r) {
		fillOvalUser(cx - r, cy - r, r * 2, r * 2);
	}

	private void fillOvalUser(double x, double y, double w, double h) {
		if (w <= 0 || h <= 0) {
			return;
		}
		updatePaint();
		if (paintKind == PAINT_FALLBACK) {
			fallbackFill(new Ellipse2D.Double(x, y, w, h));
			return;
		}
		PathData p = rec.path;
		ovalPath(p, x, y, w, h);
		if (!p.isEmpty() && beginPaint()) {
			emitFans(p);
		}
	}

	@Override
	public void fillArc(int x, int y, int w, int h, int start, int extent) {
		if (w <= 0 || h <= 0) {
			return;
		}
		fillShape(new Arc2D.Double(x, y, w, h, start, extent, Arc2D.PIE));
	}

	@Override
	public void fillPolygon(int[] xs, int[] ys, int n) {
		if (n < 3) {
			return;
		}
		PathData p = rec.path;
		p.clear();
		p.windingRule = Path2D.WIND_EVEN_ODD; // java.awt.Polygon semantics
		p.beginSubpath();
		for (int i = 0; i < n; i++) {
			p.add(tx(xs[i], ys[i]), ty(xs[i], ys[i]));
		}
		p.endSubpath(true);
		fillPolygonPath(p, new java.awt.Polygon(xs, ys, n));
	}

	@Override
	public void fillPolygon(float[] xy, int n) {
		if (n < 3) {
			return;
		}
		PathData p = rec.path;
		p.clear();
		p.windingRule = Path2D.WIND_NON_ZERO;
		p.beginSubpath();
		for (int i = 0; i < n; i++) {
			p.add(tx(xy[i * 2], xy[i * 2 + 1]), ty(xy[i * 2], xy[i * 2 + 1]));
		}
		p.endSubpath(true);
		fillPolygonPath(p, null);
	}

	private void fillPolygonPath(PathData p, Shape original) {
		updatePaint();
		if (paintKind == PAINT_FALLBACK) {
			if (original != null) {
				fallbackFill(original);
			}
			return;
		}
		fillPath(p);
	}

	@Override
	public void fillTriangle(float x1, float y1, float x2, float y2, float x3, float y3) {
		updatePaint();
		if (paintKind == PAINT_FALLBACK) {
			super.fillTriangle(x1, y1, x2, y2, x3, y3);
			return;
		}
		if (!beginPaint()) {
			return;
		}
		tri(tx(x1, y1), ty(x1, y1), tx(x2, y2), ty(x2, y2), tx(x3, y3), ty(x3, y3));
	}

	// ---- upgraded per-vertex colour routes

	@Override
	public void fillRectGradient(float x, float y, float w, float h, Color topLeft, Color topRight,
			Color bottomRight, Color bottomLeft) {
		if (w <= 0 || h <= 0 || clipEmpty()) {
			return;
		}
		ensureClipMask();
		stencilState(clipIsShape ? S_CLIP_TEST : S_NONE, rec.glyphs.whiteTexture(), SAMPLER_LINEAR_CLAMP, 0);
		float u = rec.glyphs.whiteU, v = rec.glyphs.whiteV;
		float x0 = tx(x, y), y0 = ty(x, y), x1 = tx(x + w, y), y1 = ty(x + w, y);
		float x2 = tx(x + w, y + h), y2 = ty(x + w, y + h), x3 = tx(x, y + h), y3 = ty(x, y + h);
		int c0 = premul(topLeft.getRGB(), extraAlpha), c1 = premul(topRight.getRGB(), extraAlpha);
		int c2 = premul(bottomRight.getRGB(), extraAlpha), c3 = premul(bottomLeft.getRGB(), extraAlpha);
		long a = dl.reserve(6);
		DrawList.put(a, x0, y0, u, v, c0);
		DrawList.put(a + 20, x1, y1, u, v, c1);
		DrawList.put(a + 40, x2, y2, u, v, c2);
		DrawList.put(a + 60, x0, y0, u, v, c0);
		DrawList.put(a + 80, x2, y2, u, v, c2);
		DrawList.put(a + 100, x3, y3, u, v, c3);
	}

	@Override
	public void fillTriangles(float[] xy, int[] argb, int vertexCount) {
		vertexCount -= vertexCount % 3;
		if (vertexCount <= 0 || clipEmpty()) {
			return;
		}
		ensureClipMask();
		stencilState(clipIsShape ? S_CLIP_TEST : S_NONE, rec.glyphs.whiteTexture(), SAMPLER_LINEAR_CLAMP, 0);
		float u = rec.glyphs.whiteU, v = rec.glyphs.whiteV;
		long a = dl.reserve(vertexCount);
		for (int i = 0; i < vertexCount; i++, a += 20) {
			float px = xy[i * 2], py = xy[i * 2 + 1];
			DrawList.put(a, tx(px, py), ty(px, py), u, v, premul(argb[i], extraAlpha));
		}
	}

	// ==================================================================
	// Geometry builders (device space)
	// ==================================================================

	private int arcSegments(double radiusDevice, double angle) {
		if (radiusDevice <= 0.5) {
			return 1;
		}
		double step = 2 * Math.acos(Math.max(0, 1 - 0.2 / radiusDevice));
		int n = (int) Math.ceil(angle / Math.max(step, 0.02));
		return Math.max(1, Math.min(n, 128));
	}

	private void roundRectPath(PathData p, double x, double y, double w, double h, double arcW, double arcH) {
		p.clear();
		p.windingRule = Path2D.WIND_NON_ZERO;
		double rx = Math.min(Math.abs(arcW), w) / 2, ry = Math.min(Math.abs(arcH), h) / 2;
		p.beginSubpath();
		if (rx <= 0 || ry <= 0) {
			p.add(tx(x, y), ty(x, y));
			p.add(tx(x + w, y), ty(x + w, y));
			p.add(tx(x + w, y + h), ty(x + w, y + h));
			p.add(tx(x, y + h), ty(x, y + h));
			p.endSubpath(true);
			return;
		}
		int n = arcSegments(Math.max(rx, ry) * txScale(), Math.PI / 2);
		// corners: top-right, bottom-right, bottom-left, top-left (clockwise in y-down)
		corner(p, x + w - rx, y + ry, rx, ry, -Math.PI / 2, n);
		corner(p, x + w - rx, y + h - ry, rx, ry, 0, n);
		corner(p, x + rx, y + h - ry, rx, ry, Math.PI / 2, n);
		corner(p, x + rx, y + ry, rx, ry, Math.PI, n);
		p.endSubpath(true);
	}

	private void corner(PathData p, double cx, double cy, double rx, double ry, double a0, int n) {
		for (int i = 0; i <= n; i++) {
			double a = a0 + (Math.PI / 2) * i / n;
			double px = cx + Math.cos(a) * rx, py = cy + Math.sin(a) * ry;
			p.add(tx(px, py), ty(px, py));
		}
	}

	private void ovalPath(PathData p, double x, double y, double w, double h) {
		p.clear();
		p.windingRule = Path2D.WIND_NON_ZERO;
		double rx = w / 2, ry = h / 2, cx = x + rx, cy = y + ry;
		int n = Math.max(8, arcSegments(Math.max(rx, ry) * txScale(), Math.PI * 2));
		p.beginSubpath();
		for (int i = 0; i < n; i++) {
			double a = Math.PI * 2 * i / n;
			double px = cx + Math.cos(a) * rx, py = cy + Math.sin(a) * ry;
			p.add(tx(px, py), ty(px, py));
		}
		p.endSubpath(true);
	}

	// ==================================================================
	// Strokes
	// ==================================================================

	@Override
	public void draw(Shape s) {
		if (clipEmpty()) {
			return;
		}
		updatePaint();
		if (!(stroke instanceof BasicStroke) || paintKind == PAINT_FALLBACK) {
			Shape outline = stroke.createStrokedShape(s);
			if (paintKind == PAINT_FALLBACK) {
				fallbackFill(outline);
			} else {
				fillShape(outline);
			}
			return;
		}
		if (s instanceof Rectangle2D && txKind <= 1) {
			Rectangle2D r = (Rectangle2D) s;
			if (strokeRectFast(r.getX(), r.getY(), r.getWidth(), r.getHeight())) {
				return;
			}
		}
		if (s instanceof Line2D) {
			Line2D l = (Line2D) s;
			strokeLine(l.getX1(), l.getY1(), l.getX2(), l.getY2());
			return;
		}
		PathData p = rec.path;
		if (s instanceof RoundRectangle2D) {
			RoundRectangle2D r = (RoundRectangle2D) s;
			roundRectPath(p, r.getX(), r.getY(), r.getWidth(), r.getHeight(), r.getArcWidth(), r.getArcHeight());
		} else if (s instanceof Ellipse2D) {
			Ellipse2D e = (Ellipse2D) s;
			ovalPath(p, e.getX(), e.getY(), e.getWidth(), e.getHeight());
		} else {
			p.load(s, transform, FLATNESS);
		}
		strokePath(p, (BasicStroke) stroke);
	}

	@Override
	public void drawLine(int x1, int y1, int x2, int y2) {
		strokeLine(x1, y1, x2, y2);
	}

	@Override
	public void drawLine(float x1, float y1, float x2, float y2) {
		strokeLine(x1, y1, x2, y2);
	}

	@Override
	public void drawLine(float x1, float y1, float x2, float y2, float width) {
		Stroke old = stroke;
		stroke = new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER);
		strokeLine(x1, y1, x2, y2);
		stroke = old;
	}

	private void strokeLine(double x1, double y1, double x2, double y2) {
		if (clipEmpty()) {
			return;
		}
		updatePaint();
		if (!(stroke instanceof BasicStroke) || paintKind == PAINT_FALLBACK
				|| ((BasicStroke) stroke).getDashArray() != null) {
			PathData p = rec.path;
			if (stroke instanceof BasicStroke && paintKind != PAINT_FALLBACK) {
				p.clear();
				p.beginSubpath();
				p.add(tx(x1, y1), ty(x1, y1));
				p.add(tx(x2, y2), ty(x2, y2));
				p.endSubpath(false);
				if (p.points == 1) {
					// zero-length: keep a degenerate point for caps
					p.add(tx(x2, y2) + 1e-4f, ty(x2, y2));
				}
				strokePath(p, (BasicStroke) stroke);
				return;
			}
			draw(new Line2D.Double(x1, y1, x2, y2));
			return;
		}
		BasicStroke bs = (BasicStroke) stroke;
		StrokeParams sp = strokeParams(bs);
		if (sp == null) {
			return;
		}
		float ax = tx(x1, y1), ay = ty(x1, y1), bx = tx(x2, y2), by = ty(x2, y2);
		if (sp.normalize) {
			ax = norm(ax);
			ay = norm(ay);
			bx = norm(bx);
			by = norm(by);
		}
		if (!beginStrokePaint(sp, false)) {
			return;
		}
		segment(ax, ay, bx, by, sp.hw, sp.cap != BasicStroke.CAP_BUTT ? sp.hw : 0,
				sp.cap != BasicStroke.CAP_BUTT ? sp.hw : 0, sp);
		if (sp.cap == BasicStroke.CAP_ROUND && sp.hw > 1.5f) {
			// round caps on thick lines
			disc(ax, ay, sp.hw);
			disc(bx, by, sp.hw);
		}
		endStrokePaint(sp);
	}

	@Override
	public void drawRect(int x, int y, int w, int h) {
		if (w < 0 || h < 0) {
			return;
		}
		drawRectUser(x, y, w, h);
	}

	@Override
	public void drawRect(float x, float y, float w, float h) {
		if (w < 0 || h < 0) {
			return;
		}
		drawRectUser(x, y, w, h);
	}

	private void drawRectUser(double x, double y, double w, double h) {
		if (clipEmpty()) {
			return;
		}
		updatePaint();
		if (txKind <= 1 && stroke instanceof BasicStroke && paintKind != PAINT_FALLBACK
				&& strokeRectFast(x, y, w, h)) {
			return;
		}
		draw(new Rectangle2D.Double(x, y, w, h));
	}

	/** Axis-aligned rectangle outline as four non-overlapping bars. */
	private boolean strokeRectFast(double x, double y, double w, double h) {
		BasicStroke bs = (BasicStroke) stroke;
		if (bs.getDashArray() != null || bs.getLineJoin() != BasicStroke.JOIN_MITER) {
			return false;
		}
		StrokeParams sp = strokeParams(bs);
		if (sp == null) {
			return true;
		}
		double ax = x * m00 + m02, bx = (x + w) * m00 + m02, ay = y * m11 + m12, by = (y + h) * m11 + m12;
		float x0 = (float) Math.min(ax, bx), x1 = (float) Math.max(ax, bx);
		float y0 = (float) Math.min(ay, by), y1 = (float) Math.max(ay, by);
		if (sp.normalize) {
			x0 = norm(x0);
			x1 = norm(x1);
			y0 = norm(y0);
			y1 = norm(y1);
		}
		float hw = sp.hw;
		float ox0 = x0 - hw, ox1 = x1 + hw, oy0 = y0 - hw, oy1 = y1 + hw;
		float ix0 = x0 + hw, ix1 = x1 - hw, iy0 = y0 + hw, iy1 = y1 - hw;
		if (sp.normalize) {
			ox0 = snap(ox0);
			ox1 = snap(ox1);
			oy0 = snap(oy0);
			oy1 = snap(oy1);
			ix0 = snap(ix0);
			ix1 = snap(ix1);
			iy0 = snap(iy0);
			iy1 = snap(iy1);
		}
		if (!beginStrokePaint(sp, false)) {
			return true;
		}
		if (ix1 <= ix0 || iy1 <= iy0) {
			rect(ox0, oy0, ox1, oy1);
		} else {
			rect(ox0, oy0, ox1, iy0); // top
			rect(ox0, iy1, ox1, oy1); // bottom
			rect(ox0, iy0, ix0, iy1); // left
			rect(ix1, iy0, ox1, iy1); // right
		}
		endStrokePaint(sp);
		return true;
	}

	@Override
	public void drawRoundRect(int x, int y, int w, int h, int arcW, int arcH) {
		drawRoundRect((float) x, (float) y, (float) w, (float) h, (float) arcW, (float) arcH);
	}

	@Override
	public void drawRoundRect(float x, float y, float w, float h, float arcW, float arcH) {
		if (w < 0 || h < 0) {
			return;
		}
		draw(new RoundRectangle2D.Double(x, y, w, h, arcW, arcH));
	}

	@Override
	public void drawOval(int x, int y, int w, int h) {
		drawOval((float) x, (float) y, (float) w, (float) h);
	}

	@Override
	public void drawOval(float x, float y, float w, float h) {
		if (w < 0 || h < 0) {
			return;
		}
		draw(new Ellipse2D.Double(x, y, w, h));
	}

	@Override
	public void drawCircle(float cx, float cy, float r) {
		drawOval(cx - r, cy - r, r * 2, r * 2);
	}

	@Override
	public void drawArc(int x, int y, int w, int h, int start, int extent) {
		if (w < 0 || h < 0) {
			return;
		}
		draw(new Arc2D.Double(x, y, w, h, start, extent, Arc2D.OPEN));
	}

	@Override
	public void drawPolyline(int[] xs, int[] ys, int n) {
		if (n < 2) {
			return;
		}
		Path2D.Double path = new Path2D.Double(Path2D.WIND_NON_ZERO, n);
		path.moveTo(xs[0], ys[0]);
		for (int i = 1; i < n; i++) {
			path.lineTo(xs[i], ys[i]);
		}
		draw(path);
	}

	@Override
	public void drawPolygon(int[] xs, int[] ys, int n) {
		if (n < 2) {
			return;
		}
		draw(new java.awt.Polygon(xs, ys, n));
	}

	@Override
	public void drawPolyline(float[] xy, int n, float width) {
		if (n < 2 || clipEmpty()) {
			return;
		}
		PathData p = rec.path;
		p.clear();
		p.beginSubpath();
		for (int i = 0; i < n; i++) {
			p.add(tx(xy[i * 2], xy[i * 2 + 1]), ty(xy[i * 2], xy[i * 2 + 1]));
		}
		p.endSubpath(false);
		strokePath(p, new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
	}

	/** Resolved stroke parameters in device space. */
	private static final class StrokeParams {
		float hw;
		int cap, join;
		float miterLimit;
		boolean normalize;
		/** Device line width was below one pixel: drawn one pixel wide but fainter. */
		float alphaScale;
		boolean union;
		/** Normalisation shift: 0.5 for odd device widths, 0 for even. */
		float offset;
		/** Pixel snap axis-aligned pieces (only when the whole path is axis aligned). */
		boolean snap;
	}

	private final StrokeParams strokeParams = new StrokeParams();

	private StrokeParams strokeParams(BasicStroke bs) {
		StrokeParams sp = strokeParams;
		double scale = txScale();
		double devW = bs.getLineWidth() * scale;
		sp.alphaScale = 1f;
		if (devW < 1) {
			if (aaShapes && bs.getLineWidth() > 0) {
				// Thin antialiased lines fade instead of vanishing, like Java2D's coverage.
				sp.alphaScale = (float) Math.max(devW, 0.1);
			}
			devW = 1;
		}
		sp.hw = (float) (devW / 2);
		sp.cap = bs.getEndCap();
		sp.join = bs.getLineJoin();
		sp.miterLimit = bs.getMiterLimit();
		sp.normalize = !strokePure && txKind <= 1;
		sp.offset = sp.normalize && (Math.round(devW) & 1) == 1 ? 0.5f : 0f;
		sp.snap = sp.normalize;
		return sp;
	}

	/**
	 * Stroke normalisation (Java2D's STROKE_NORMALIZE): odd pixel widths are
	 * centred on pixel centres, even widths on pixel edges, so lines at integer
	 * coordinates come out crisp. A constant shift (rather than snapping every
	 * point) keeps flattened curves smooth.
	 */
	private float norm(float v) {
		return v + strokeParams.offset;
	}

	/**
	 * Begins paint for stroke geometry. Translucent multi-segment strokes go
	 * through the stencil so overlapping pieces are painted once.
	 */
	private boolean beginStrokePaint(StrokeParams sp, boolean overlapping) {
		if (clipEmpty()) {
			return false;
		}
		updatePaint();
		if (!resolvePaintTexture()) {
			return false;
		}
		boolean faint = sp.alphaScale < 1f;
		if (faint) {
			if (paintKind == PAINT_SOLID) {
				int a = (int) (((solidRgba >>> 24) & 0xFF) * sp.alphaScale);
				int r = (int) ((solidRgba & 0xFF) * sp.alphaScale);
				int g = (int) (((solidRgba >>> 8) & 0xFF) * sp.alphaScale);
				int b = (int) (((solidRgba >>> 16) & 0xFF) * sp.alphaScale);
				savedRgba = solidRgba;
				solidRgba = r | g << 8 | b << 16 | a << 24;
			} else {
				savedRgba = paintVertexRgba;
				paintVertexRgba = whiteRgba(extraAlpha * sp.alphaScale);
			}
		}
		boolean opaque = paintOpaque && !faint && blend == BLEND_SRC_OVER;
		sp.union = overlapping && !opaque;
		ensureClipMask();
		if (sp.union) {
			stencilState(S_FILL_UNION, rec.glyphs.whiteTexture(), SAMPLER_LINEAR_CLAMP, 0);
			unionMinX = unionMinY = Float.POSITIVE_INFINITY;
			unionMaxX = unionMaxY = Float.NEGATIVE_INFINITY;
		} else {
			if (paintKind == PAINT_SOLID && solidRgba == 0 && blend == BLEND_SRC_OVER) {
				restoreFaint(sp);
				return false;
			}
			paintState(clipIsShape ? S_CLIP_TEST : S_NONE);
		}
		return true;
	}

	private int savedRgba;
	private float unionMinX, unionMinY, unionMaxX, unionMaxY;

	private void endStrokePaint(StrokeParams sp) {
		if (sp.union) {
			paintState(clipIsShape ? S_COVER_CLIP : S_COVER);
			if (unionMaxX >= unionMinX) {
				rect((float) Math.floor(unionMinX) - 1, (float) Math.floor(unionMinY) - 1,
						(float) Math.ceil(unionMaxX) + 1, (float) Math.ceil(unionMaxY) + 1);
			}
		}
		restoreFaint(sp);
	}

	private void restoreFaint(StrokeParams sp) {
		if (sp.alphaScale < 1f) {
			if (paintKind == PAINT_SOLID) {
				solidRgba = savedRgba;
			} else {
				paintVertexRgba = savedRgba;
			}
		}
	}

	private void track(float x, float y, float r) {
		unionMinX = Math.min(unionMinX, x - r);
		unionMinY = Math.min(unionMinY, y - r);
		unionMaxX = Math.max(unionMaxX, x + r);
		unionMaxY = Math.max(unionMaxY, y + r);
	}

	/**
	 * One stroked segment a→b, half width {@code hw}, extended by {@code extA} /
	 * {@code extB} along its direction. Axis-aligned pieces are pixel snapped.
	 */
	private void segment(float ax, float ay, float bx, float by, float hw, float extA, float extB, StrokeParams sp) {
		float dx = bx - ax, dy = by - ay;
		float len = (float) Math.sqrt(dx * dx + dy * dy);
		if (len < 1e-6f) {
			if (extA > 0 || extB > 0) {
				float r = Math.max(extA, extB);
				rect(ax - r, ay - r, ax + r, ay + r);
				if (sp.union) {
					track(ax, ay, r);
				}
			}
			return;
		}
		float ux = dx / len, uy = dy / len;
		float sax = ax - ux * extA, say = ay - uy * extA;
		float sbx = bx + ux * extB, sby = by + uy * extB;
		if (sp.union) {
			track(sax, say, hw);
			track(sbx, sby, hw);
		}
		if (sp.snap && (Math.abs(dx) < 1e-4f || Math.abs(dy) < 1e-4f)) {
			float x0 = Math.min(sax, sbx), x1 = Math.max(sax, sbx);
			float y0 = Math.min(say, sby), y1 = Math.max(say, sby);
			if (Math.abs(dx) < 1e-4f) {
				x0 -= hw;
				x1 += hw;
			} else {
				y0 -= hw;
				y1 += hw;
			}
			x0 = snap(x0);
			x1 = snap(x1);
			y0 = snap(y0);
			y1 = snap(y1);
			if (x1 > x0 && y1 > y0) {
				rect(x0, y0, x1, y1);
			}
			return;
		}
		if (!sp.union && hw <= FEATHER_MAX_HALF_WIDTH) {
			featherSegment(sax, say, sbx, sby, ux, uy, hw);
			return;
		}
		float nx = -uy * hw, ny = ux * hw;
		quad(sax + nx, say + ny, sbx + nx, sby + ny, sbx - nx, sby - ny, sax - nx, say - ny);
	}

	/** Strokes at most this half width (device px) get analytically antialiased edges. */
	private static final float FEATHER_MAX_HALF_WIDTH = 1.25f;

	/**
	 * Thin diagonal stroke as a solid core plus one pixel of linear falloff on
	 * each side. MSAA alone leaves one pixel lines uneven; this keeps their
	 * weight constant along the line.
	 */
	private void featherSegment(float ax, float ay, float bx, float by, float ux, float uy, float hw) {
		float core = Math.max(0f, hw - 0.5f);
		float outer = hw + 0.5f;
		float px = -uy, py = ux;
		int strips = core > 0 ? 3 : 2;
		long a = dl.reserve(strips * 6);
		// left feather: outer (alpha 0) -> core (alpha 1)
		a = band(a, ax, ay, bx, by, px, py, outer, 0f, core, 1f);
		if (core > 0) {
			a = band(a, ax, ay, bx, by, px, py, core, 1f, -core, 1f);
		}
		band(a, ax, ay, bx, by, px, py, -core, 1f, -outer, 0f);
	}

	private long band(long a, float ax, float ay, float bx, float by, float px, float py, float o0, float a0, float o1,
			float a1) {
		float ax0 = ax + px * o0, ay0 = ay + py * o0, bx0 = bx + px * o0, by0 = by + py * o0;
		float ax1 = ax + px * o1, ay1 = ay + py * o1, bx1 = bx + px * o1, by1 = by + py * o1;
		pvA(a, ax0, ay0, a0);
		pvA(a + 20, bx0, by0, a0);
		pvA(a + 40, bx1, by1, a1);
		pvA(a + 60, ax0, ay0, a0);
		pvA(a + 80, bx1, by1, a1);
		pvA(a + 100, ax1, ay1, a1);
		return a + 120;
	}

	private void disc(float cx, float cy, float r) {
		int n = Math.max(8, arcSegments(r, Math.PI * 2));
		long a = dl.reserve(n * 3);
		float px = cx + r, py = cy;
		for (int i = 1; i <= n; i++) {
			double ang = Math.PI * 2 * i / n;
			float qx = cx + (float) Math.cos(ang) * r, qy = cy + (float) Math.sin(ang) * r;
			pv(a, cx, cy);
			pv(a + 20, px, py);
			pv(a + 40, qx, qy);
			a += 60;
			px = qx;
			py = qy;
		}
		if (strokeParams.union) {
			track(cx, cy, r);
		}
	}

	/** Strokes every subpath of a device-space path. */
	private void strokePath(PathData path, BasicStroke bs) {
		if (path.points == 0 || clipEmpty()) {
			return;
		}
		StrokeParams sp = strokeParams(bs);
		if (sp == null) {
			return;
		}
		PathData p = path;
		float[] dash = bs.getDashArray();
		if (dash != null) {
			double scale = txScale();
			float[] d = new float[dash.length];
			boolean any = false;
			for (int i = 0; i < dash.length; i++) {
				d[i] = (float) (dash[i] * scale);
				any |= d[i] > 0;
			}
			if (any) {
				PathData out = path == rec.path ? rec.path2 : rec.path;
				path.dash(out, d, (float) (bs.getDashPhase() * scale));
				p = out;
			}
		}
		if (sp.normalize) {
			for (int i = 0; i < p.points * 2; i++) {
				p.xy[i] = norm(p.xy[i]);
			}
			sp.snap = allAxis(p);
		}
		boolean single = p.subpaths == 1 && p.count[0] <= 2 && !p.closed[0];
		if (!beginStrokePaint(sp, !single)) {
			return;
		}
		float hw = sp.hw;
		for (int s = 0; s < p.subpaths; s++) {
			int n = p.count[s], st = p.start[s];
			boolean closed = p.closed[s] && n > 2;
			if (n == 1) {
				if (sp.cap == BasicStroke.CAP_ROUND) {
					disc(p.xy[st * 2], p.xy[st * 2 + 1], hw);
				} else if (sp.cap == BasicStroke.CAP_SQUARE) {
					segment(p.xy[st * 2], p.xy[st * 2 + 1], p.xy[st * 2], p.xy[st * 2 + 1], hw, hw, hw, sp);
				}
				continue;
			}
			int segs = closed ? n : n - 1;
			for (int i = 0; i < segs; i++) {
				int a = st + i, b = st + (i + 1) % n;
				float ax = p.xy[a * 2], ay = p.xy[a * 2 + 1], bx = p.xy[b * 2], by = p.xy[b * 2 + 1];
				boolean first = !closed && i == 0, last = !closed && i == segs - 1;
				float extA = 0, extB = 0;
				if (first && sp.cap == BasicStroke.CAP_SQUARE) {
					extA = hw;
				}
				if (last && sp.cap == BasicStroke.CAP_SQUARE) {
					extB = hw;
				}
				// Joints between two axis-aligned segments become square corners by extension.
				if (sp.snap && isAxis(ax, ay, bx, by)) {
					if (!first && joinIsAxis(p, st, n, i, closed, true)) {
						extA = Math.max(extA, hw);
					}
					if (!last && joinIsAxis(p, st, n, i, closed, false)) {
						extB = Math.max(extB, hw);
					}
				}
				segment(ax, ay, bx, by, hw, extA, extB, sp);
				if (first && sp.cap == BasicStroke.CAP_ROUND && hw > 1f) {
					disc(ax, ay, hw);
				}
				if (last && sp.cap == BasicStroke.CAP_ROUND && hw > 1f) {
					disc(bx, by, hw);
				}
			}
			// joins
			int joins = closed ? n : n - 2;
			for (int j = 0; j < joins; j++) {
				int vi = closed ? j : j + 1;
				int prev = st + (vi - 1 + n) % n, cur = st + vi, next = st + (vi + 1) % n;
				join(p.xy[prev * 2], p.xy[prev * 2 + 1], p.xy[cur * 2], p.xy[cur * 2 + 1], p.xy[next * 2],
						p.xy[next * 2 + 1], sp);
			}
		}
		endStrokePaint(sp);
	}

	/** True when every segment of the path is horizontal or vertical. */
	private static boolean allAxis(PathData p) {
		for (int sp = 0; sp < p.subpaths; sp++) {
			int n = p.count[sp], st = p.start[sp];
			int segs = p.closed[sp] ? n : n - 1;
			for (int i = 0; i < segs; i++) {
				int a = st + i, b = st + (i + 1) % n;
				if (!isAxis(p.xy[a * 2], p.xy[a * 2 + 1], p.xy[b * 2], p.xy[b * 2 + 1])) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean isAxis(float ax, float ay, float bx, float by) {
		return Math.abs(ax - bx) < 1e-4f || Math.abs(ay - by) < 1e-4f;
	}

	/** Whether the joint at the start (or end) of segment i connects two perpendicular axis-aligned segments. */
	private static boolean joinIsAxis(PathData p, int st, int n, int i, boolean closed, boolean atStart) {
		int a, b, c;
		if (atStart) {
			a = st + (i - 1 + n) % n;
			b = st + i;
			c = st + (i + 1) % n;
		} else {
			a = st + i;
			b = st + (i + 1) % n;
			c = st + (i + 2) % n;
			if (!closed && i + 2 >= n) {
				return false;
			}
		}
		if (!closed && atStart && i == 0) {
			return false;
		}
		return isAxis(p.xy[a * 2], p.xy[a * 2 + 1], p.xy[b * 2], p.xy[b * 2 + 1])
				&& isAxis(p.xy[b * 2], p.xy[b * 2 + 1], p.xy[c * 2], p.xy[c * 2 + 1]);
	}

	private void join(float px, float py, float cx, float cy, float nx2, float ny2, StrokeParams sp) {
		float d1x = cx - px, d1y = cy - py, d2x = nx2 - cx, d2y = ny2 - cy;
		float l1 = (float) Math.sqrt(d1x * d1x + d1y * d1y), l2 = (float) Math.sqrt(d2x * d2x + d2y * d2y);
		if (l1 < 1e-6f || l2 < 1e-6f) {
			return;
		}
		d1x /= l1;
		d1y /= l1;
		d2x /= l2;
		d2y /= l2;
		float cross = d1x * d2y - d1y * d2x;
		float dot = d1x * d2x + d1y * d2y;
		if (Math.abs(cross) < 1e-4f && dot > 0) {
			return; // straight
		}
		if (sp.snap && isAxis(px, py, cx, cy) && isAxis(cx, cy, nx2, ny2)) {
			return; // handled by segment extension
		}
		float hw = sp.hw;
		if (!sp.union && hw <= FEATHER_MAX_HALF_WIDTH) {
			return; // feathered thin strokes overlap enough at joints
		}
		if (sp.join == BasicStroke.JOIN_ROUND && hw > 1f) {
			disc(cx, cy, hw);
			return;
		}
		// Outer side normals.
		float side = cross > 0 ? -1 : 1;
		float n1x = -d1y * hw * side, n1y = d1x * hw * side;
		float n2x = -d2y * hw * side, n2y = d2x * hw * side;
		if (sp.join == BasicStroke.JOIN_MITER || sp.join == BasicStroke.JOIN_ROUND) {
			float mx = n1x + n2x, my = n1y + n2y;
			float ml = (float) Math.sqrt(mx * mx + my * my);
			if (ml > 1e-6f) {
				// cos(theta/2) = |n1+n2| / (2 hw); miter length = hw / cos(theta/2)
				float cosHalf = ml / (2 * hw);
				float miter = hw / Math.max(cosHalf, 1e-6f);
				if (miter / hw <= sp.miterLimit || sp.join == BasicStroke.JOIN_ROUND) {
					float scale = Math.min(miter, hw * sp.miterLimit) / ml;
					float tipx = cx + mx * scale, tipy = cy + my * scale;
					tri(cx, cy, cx + n1x, cy + n1y, tipx, tipy);
					tri(cx, cy, tipx, tipy, cx + n2x, cy + n2y);
					if (strokeParams.union) {
						track(tipx, tipy, 0);
					}
					return;
				}
			}
		}
		// bevel
		tri(cx, cy, cx + n1x, cy + n1y, cx + n2x, cy + n2y);
	}

	@Override
	public boolean hit(Rectangle rect, Shape s, boolean onStroke) {
		if (onStroke) {
			s = stroke.createStrokedShape(s);
		}
		return transform.createTransformedShape(s).intersects(rect);
	}

	// ==================================================================
	// Fallback for paints the GPU path can't express (radial gradients etc.)
	// ==================================================================

	private void fallbackFill(Shape userShape) {
		if (clipEmpty()) {
			return;
		}
		Rectangle2D db = transform.createTransformedShape(userShape).getBounds2D();
		int x0 = Math.max(scX, (int) Math.floor(db.getMinX()));
		int y0 = Math.max(scY, (int) Math.floor(db.getMinY()));
		int x1 = Math.min(scX + scW, (int) Math.ceil(db.getMaxX()));
		int y1 = Math.min(scY + scH, (int) Math.ceil(db.getMaxY()));
		if (x1 <= x0 || y1 <= y0) {
			return;
		}
		int w = Math.min(x1 - x0, 4096), h = Math.min(y1 - y0, 4096);
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
		java.awt.Graphics2D g = img.createGraphics();
		g.setRenderingHints(hints);
		AffineTransform t = AffineTransform.getTranslateInstance(-x0, -y0);
		t.concatenate(transform);
		g.setTransform(t);
		g.setPaint(paint);
		g.fill(userShape);
		g.dispose();
		blitDevice(img, x0, y0, w, h);
	}

	/** Draws an image 1:1 at a device position (no transform), honouring clip and composite. */
	private void blitDevice(BufferedImage img, int x, int y, int w, int h) {
		TextureRef t = rec.textures.transientTexture(img);
		if (t == null) {
			return;
		}
		if (clipEmpty()) {
			return;
		}
		ensureClipMask();
		stencilState(clipIsShape ? S_CLIP_TEST : S_NONE, t, SAMPLER_NEAREST_CLAMP, t.premultiplied ? 1 : 0);
		int c = whiteRgba(extraAlpha);
		long a = dl.reserve(6);
		DrawList.put(a, x, y, 0, 0, c);
		DrawList.put(a + 20, x + w, y, 1, 0, c);
		DrawList.put(a + 40, x + w, y + h, 1, 1, c);
		DrawList.put(a + 60, x, y, 0, 0, c);
		DrawList.put(a + 80, x + w, y + h, 1, 1, c);
		DrawList.put(a + 100, x, y + h, 0, 1, c);
	}

	// ==================================================================
	// Images
	// ==================================================================

	@Override
	public void drawFrame(BufferedImage frame, int x, int y, int width, int height) {
		if (clipEmpty() || width == 0 || height == 0)
			return;
		TextureRef texture = rec.textures.frame(frame);
		if (texture != null)
			texturedQuad(texture, x, y, x + width, y + height, 0, 0, 1, 1);
	}

	@Override
	public boolean drawImage(Image img, int x, int y, ImageObserver observer) {
		if (img == null) {
			return true;
		}
		int w = img.getWidth(null), h = img.getHeight(null);
		if (w < 0 || h < 0) {
			rec.textures.get(img, observer);
			return false;
		}
		return imageQuad(img, x, y, x + w, y + h, 0, 0, w, h, null, observer);
	}

	@Override
	public boolean drawImage(Image img, int x, int y, int width, int height, ImageObserver observer) {
		if (img == null) {
			return true;
		}
		if (width == 0 || height == 0) {
			return true;
		}
		int w = img.getWidth(null), h = img.getHeight(null);
		if (w < 0 || h < 0) {
			rec.textures.get(img, observer);
			return false;
		}
		return imageQuad(img, x, y, x + width, y + height, 0, 0, w, h, null, observer);
	}

	@Override
	public boolean drawImage(Image img, int x, int y, Color bgcolor, ImageObserver observer) {
		if (img == null) {
			return true;
		}
		int w = img.getWidth(null), h = img.getHeight(null);
		if (w < 0 || h < 0) {
			rec.textures.get(img, observer);
			return false;
		}
		return imageQuad(img, x, y, x + w, y + h, 0, 0, w, h, bgcolor, observer);
	}

	@Override
	public boolean drawImage(Image img, int x, int y, int width, int height, Color bgcolor,
			ImageObserver observer) {
		if (img == null) {
			return true;
		}
		if (width == 0 || height == 0) {
			return true;
		}
		int w = img.getWidth(null), h = img.getHeight(null);
		if (w < 0 || h < 0) {
			rec.textures.get(img, observer);
			return false;
		}
		return imageQuad(img, x, y, x + width, y + height, 0, 0, w, h, bgcolor, observer);
	}

	@Override
	public boolean drawImage(Image img, int dx1, int dy1, int dx2, int dy2, int sx1, int sy1, int sx2, int sy2,
			ImageObserver observer) {
		if (img == null) {
			return true;
		}
		return imageQuad(img, dx1, dy1, dx2, dy2, sx1, sy1, sx2, sy2, null, observer);
	}

	@Override
	public boolean drawImage(Image img, int dx1, int dy1, int dx2, int dy2, int sx1, int sy1, int sx2, int sy2,
			Color bgcolor, ImageObserver observer) {
		if (img == null) {
			return true;
		}
		return imageQuad(img, dx1, dy1, dx2, dy2, sx1, sy1, sx2, sy2, bgcolor, observer);
	}

	@Override
	public void drawImage(Image img, float x, float y, float w, float h) {
		if (img == null) {
			return;
		}
		int iw = img.getWidth(null), ih = img.getHeight(null);
		if (iw < 0 || ih < 0) {
			rec.textures.get(img, null);
			return;
		}
		imageQuad(img, x, y, x + w, y + h, 0, 0, iw, ih, null, null);
	}

	@Override
	public void drawImage(Image img, float dx, float dy, float dw, float dh, float sx, float sy, float sw,
			float sh) {
		if (img == null) {
			return;
		}
		imageQuad(img, dx, dy, dx + dw, dy + dh, sx, sy, sx + sw, sy + sh, null, null);
	}

	@Override
	public void drawImageTinted(Image img, float x, float y, float w, float h, Color tint) {
		if (img == null || tint == null) {
			return;
		}
		int iw = img.getWidth(null), ih = img.getHeight(null);
		if (iw < 0 || ih < 0) {
			rec.textures.get(img, null);
			return;
		}
		tintRgba = premul(tint.getRGB(), extraAlpha);
		try {
			imageQuad(img, x, y, x + w, y + h, 0, 0, iw, ih, null, null);
		} finally {
			tintRgba = 0;
		}
	}

	/** Non-zero while drawing a tinted image: replaces the vertex colour. */
	private int tintRgba;

	@Override
	public void invalidateImage(Image img) {
		rec.textures.invalidate(img);
	}

	@Override
	public boolean drawImage(Image img, AffineTransform xform, ImageObserver obs) {
		if (img == null) {
			return true;
		}
		int w = img.getWidth(null), h = img.getHeight(null);
		if (w < 0 || h < 0) {
			rec.textures.get(img, obs);
			return false;
		}
		if (xform == null || xform.isIdentity()) {
			return imageQuad(img, 0, 0, w, h, 0, 0, w, h, null, obs);
		}
		AffineTransform saved = transform;
		AffineTransform t = new AffineTransform(transform);
		t.concatenate(xform);
		transform = t;
		updateTx();
		try {
			return imageQuad(img, 0, 0, w, h, 0, 0, w, h, null, obs);
		} finally {
			transform = saved;
			updateTx();
		}
	}

	@Override
	public void drawImage(BufferedImage img, BufferedImageOp op, int x, int y) {
		if (img == null) {
			return;
		}
		BufferedImage out = op == null ? img : op.filter(img, null);
		drawTransient(out, x, y);
	}

	private void drawTransient(BufferedImage img, double x, double y) {
		if (clipEmpty()) {
			return;
		}
		TextureRef t = rec.textures.transientTexture(img);
		if (t != null) {
			texturedQuad(t, x, y, x + img.getWidth(), y + img.getHeight(), 0, 0, 1, 1);
		}
	}

	@Override
	public void drawRenderedImage(RenderedImage img, AffineTransform xform) {
		if (img == null) {
			return;
		}
		BufferedImage bi;
		if (img instanceof BufferedImage) {
			bi = (BufferedImage) img;
		} else {
			ColorModel cm = img.getColorModel();
			WritableRaster raster = cm.createCompatibleWritableRaster(img.getWidth(), img.getHeight());
			img.copyData(raster);
			Hashtable<String, Object> props = new Hashtable<String, Object>();
			bi = new BufferedImage(cm, raster, cm.isAlphaPremultiplied(), props);
		}
		drawImage(bi, xform, null);
	}

	@Override
	public void drawRenderableImage(RenderableImage img, AffineTransform xform) {
		if (img != null) {
			drawRenderedImage(img.createDefaultRendering(), xform);
		}
	}

	/** Draws source rectangle (s*) of {@code img} into user rectangle (d*). */
	private boolean imageQuad(Image img, double dx1, double dy1, double dx2, double dy2, double sx1, double sy1,
			double sx2, double sy2, Color bg, ImageObserver obs) {
		if (clipEmpty()) {
			return true;
		}
		int iw = img.getWidth(null), ih = img.getHeight(null);
		if (iw <= 0 || ih <= 0) {
			if (iw < 0 || ih < 0) {
				rec.textures.get(img, obs);
				return false;
			}
			return true;
		}
		if (dx1 == dx2 || dy1 == dy2 || sx1 == sx2 || sy1 == sy2) {
			return true;
		}
		TextureRef t = rec.textures.get(img, obs);
		if (t == null) {
			return false;
		}
		if (bg != null) {
			Paint op = paint;
			Color oc = color;
			setColor(bg);
			fillRectUser(Math.min(dx1, dx2), Math.min(dy1, dy2), Math.abs(dx2 - dx1), Math.abs(dy2 - dy1));
			color = oc;
			paint = op;
			paintDirty = true;
		}
		texturedQuad(t, dx1, dy1, dx2, dy2, sx1 / iw, sy1 / ih, sx2 / iw, sy2 / ih);
		return true;
	}

	/** Quad from user (d*) with texture coordinates (u*, v*). */
	private void texturedQuad(TextureRef t, double dx1, double dy1, double dx2, double dy2, double u1, double v1,
			double u2, double v2) {
		if (clipEmpty()) {
			return;
		}
		int sampler = smoothImages ? SAMPLER_LINEAR_CLAMP : SAMPLER_NEAREST_CLAMP;
		int c = tintRgba != 0 ? tintRgba : whiteRgba(extraAlpha);
		if (c == 0 && blend == BLEND_SRC_OVER) {
			return;
		}
		if (blend == BLEND_CLEAR) {
			c = 0;
		}
		ensureClipMask();
		stencilState(clipIsShape ? S_CLIP_TEST : S_NONE, t, sampler, t.premultiplied ? 1 : 0);
		if (txKind <= 1) {
			double ax = dx1 * m00 + m02, bx = dx2 * m00 + m02, ay = dy1 * m11 + m12, by = dy2 * m11 + m12;
			// Normalise so x0 < x1, y0 < y1 while keeping texture orientation.
			double fu1 = u1, fu2 = u2, fv1 = v1, fv2 = v2;
			if (ax > bx) {
				double s = ax;
				ax = bx;
				bx = s;
				s = fu1;
				fu1 = fu2;
				fu2 = s;
			}
			if (ay > by) {
				double s = ay;
				ay = by;
				by = s;
				s = fv1;
				fv1 = fv2;
				fv2 = s;
			}
			if (!aaShapes) {
				// Pixel centres inside the destination are drawn, as in Java2D.
				double sx0 = Math.ceil(ax - 0.5), sx1 = Math.ceil(bx - 0.5);
				double sy0 = Math.ceil(ay - 0.5), sy1 = Math.ceil(by - 0.5);
				if (sx1 <= sx0 || sy1 <= sy0) {
					return;
				}
				// Keep the texture mapping of the unsnapped quad.
				double du = (fu2 - fu1) / (bx - ax), dv = (fv2 - fv1) / (by - ay);
				fu1 = fu1 + (sx0 - ax) * du;
				fu2 = fu1 + (sx1 - sx0) * du;
				fv1 = fv1 + (sy0 - ay) * dv;
				fv2 = fv1 + (sy1 - sy0) * dv;
				ax = sx0;
				bx = sx1;
				ay = sy0;
				by = sy1;
			}
			float x0 = (float) ax, x1 = (float) bx, y0 = (float) ay, y1 = (float) by;
			float a0 = (float) fu1, a1 = (float) fu2, b0 = (float) fv1, b1 = (float) fv2;
			long a = dl.reserve(6);
			DrawList.put(a, x0, y0, a0, b0, c);
			DrawList.put(a + 20, x1, y0, a1, b0, c);
			DrawList.put(a + 40, x1, y1, a1, b1, c);
			DrawList.put(a + 60, x0, y0, a0, b0, c);
			DrawList.put(a + 80, x1, y1, a1, b1, c);
			DrawList.put(a + 100, x0, y1, a0, b1, c);
		} else {
			float x0 = tx(dx1, dy1), y0 = ty(dx1, dy1), x1 = tx(dx2, dy1), y1 = ty(dx2, dy1);
			float x2 = tx(dx2, dy2), y2 = ty(dx2, dy2), x3 = tx(dx1, dy2), y3 = ty(dx1, dy2);
			float a0 = (float) u1, a1 = (float) u2, b0 = (float) v1, b1 = (float) v2;
			long a = dl.reserve(6);
			DrawList.put(a, x0, y0, a0, b0, c);
			DrawList.put(a + 20, x1, y1, a1, b0, c);
			DrawList.put(a + 40, x2, y2, a1, b1, c);
			DrawList.put(a + 60, x0, y0, a0, b0, c);
			DrawList.put(a + 80, x2, y2, a1, b1, c);
			DrawList.put(a + 100, x3, y3, a0, b1, c);
		}
	}

	@Override
	public void copyArea(int x, int y, int width, int height, int dx, int dy) {
		// Reading back the frame being recorded isn't possible; nothing in the
		// library relies on it.
	}

	// ==================================================================
	// Text
	// ==================================================================

	@Override
	public void drawString(String str, int x, int y) {
		drawString(str, (float) x, (float) y);
	}

	@Override
	public void drawString(String str, float x, float y) {
		if (str == null) {
			throw new NullPointerException("String is null");
		}
		if (str.isEmpty() || clipEmpty()) {
			return;
		}
		updatePaint();
		Font f = font;
		if (f.hasLayoutAttributes() || f.isTransformed() || needsLayout(str)) {
			new TextLayout(str, f, getFontRenderContext()).draw(this, x, y);
			return;
		}
		FontRenderContext frc = getFontRenderContext();
		FrameRecorder.Layout l = rec.layout(str, f, frc, aaText, fractional);
		drawGlyphs(f, l.codes, l.positions, l.count, x, y);
	}

	/** Bidi, combining marks and shaped scripts go through TextLayout, as in Java2D. */
	private static boolean needsLayout(String s) {
		for (int i = 0, n = s.length(); i < n; i++) {
			char c = s.charAt(i);
			if (c < 0x0300) {
				continue;
			}
			if (c <= 0x036F || (c >= 0x0590 && c <= 0x10FF) || (c >= 0x1780 && c <= 0x18AF)
					|| (c >= 0x1900 && c <= 0x1CFF) || (c >= 0x200C && c <= 0x200F) || (c >= 0x202A && c <= 0x202E)
					|| (c >= 0xA800 && c <= 0xABFF) || (c >= 0xFE00 && c <= 0xFE0F)
					|| (c >= 0xFB1D && c <= 0xFEFC)) {
				return true;
			}
			if (Character.isHighSurrogate(c) && i + 1 < n) {
				int cp = Character.toCodePoint(c, s.charAt(i + 1));
				// emoji modifiers / tags need shaping
				if ((cp >= 0x1F3FB && cp <= 0x1F3FF) || (cp >= 0xE0000 && cp <= 0xE007F)) {
					return true;
				}
				i++;
			}
		}
		return false;
	}

	@Override
	public void drawString(AttributedCharacterIterator iterator, int x, int y) {
		drawString(iterator, (float) x, (float) y);
	}

	@Override
	public void drawString(AttributedCharacterIterator iterator, float x, float y) {
		if (iterator == null) {
			throw new NullPointerException("AttributedCharacterIterator is null");
		}
		if (iterator.getBeginIndex() == iterator.getEndIndex()) {
			return;
		}
		new TextLayout(iterator, getFontRenderContext()).draw(this, x, y);
	}

	@Override
	public void drawGlyphVector(GlyphVector gv, float x, float y) {
		if (gv == null || clipEmpty()) {
			return;
		}
		int n = gv.getNumGlyphs();
		if (n == 0) {
			return;
		}
		updatePaint();
		Font f = gv.getFont();
		if ((gv.getLayoutFlags() & GlyphVector.FLAG_HAS_TRANSFORMS) != 0 || f.isTransformed()) {
			fill(gv.getOutline(x, y));
			return;
		}
		int[] codes = gv.getGlyphCodes(0, n, null);
		float[] pos = gv.getGlyphPositions(0, n, null);
		drawGlyphs(f, codes, pos, n, x, y);
	}

	private void drawGlyphs(Font f, int[] codes, float[] pos, int n, float x, float y) {
		if (clipEmpty()) {
			return;
		}
		if (paintKind != PAINT_SOLID) {
			drawGlyphOutlines(f, codes, pos, n, x, y);
			return;
		}
		if (solidRgba == 0 && blend == BLEND_SRC_OVER) {
			return;
		}
		double sx = Math.hypot(m00, m10), sy = Math.hypot(m01, m11);
		boolean axis = txKind <= 1 && m00 > 0 && m11 > 0;
		double s = Math.sqrt(sx * sy);
		float size = f.getSize2D();
		double px = size * s;
		if (px <= 0.01) {
			return;
		}
		if (px > 220) {
			drawGlyphOutlines(f, codes, pos, n, x, y);
			return;
		}
		double step = px < 24 ? 0.25 : px < 64 ? 0.5 : 1;
		double qpx = Math.max(step, Math.round(px / step) * step);
		double qs = qpx / size;
		double rx = sx / qs, ry = sy / qs;
		boolean exact = axis && Math.abs(rx - 1) < 1e-9 && Math.abs(ry - 1) < 1e-9;
		GlyphCache.Strike strike = rec.glyphs.strike(f, qs, aaText, fractional);
		ensureClipMask();
		int stencil = clipIsShape ? S_CLIP_TEST : S_NONE;
		int colorRgba = solidRgba;
		int emojiRgba = whiteRgba(extraAlpha);
		GlyphCache.Page lastPage = null;
		boolean lastColor = false;
		for (int i = 0; i < n; i++) {
			GlyphCache.Glyph g = rec.glyphs.glyph(strike, codes[i]);
			if (g.empty) {
				continue;
			}
			if (g.page != lastPage) {
				lastPage = g.page;
				stencilState(stencil, g.page.texture, SAMPLER_LINEAR_CLAMP, 0);
			}
			lastColor = g.color;
			int c = lastColor ? emojiRgba : colorRgba;
			double gx = x + pos[i * 2], gy = y + pos[i * 2 + 1];
			long a = dl.reserve(6);
			if (axis) {
				double ox = m00 * gx + m02, oy = m11 * gy + m12;
				float x0, y0, x1, y1;
				if (exact) {
					// Java2D places glyph images at the rounded origin.
					x0 = (float) (Math.floor(ox + 0.5) + g.offX);
					y0 = (float) (Math.floor(oy + 0.5) + g.offY);
					x1 = x0 + g.w;
					y1 = y0 + g.h;
				} else {
					x0 = (float) (ox + g.offX * rx);
					y0 = (float) (oy + g.offY * ry);
					x1 = (float) (x0 + g.w * rx);
					y1 = (float) (y0 + g.h * ry);
				}
				DrawList.put(a, x0, y0, g.u0, g.v0, c);
				DrawList.put(a + 20, x1, y0, g.u1, g.v0, c);
				DrawList.put(a + 40, x1, y1, g.u1, g.v1, c);
				DrawList.put(a + 60, x0, y0, g.u0, g.v0, c);
				DrawList.put(a + 80, x1, y1, g.u1, g.v1, c);
				DrawList.put(a + 100, x0, y1, g.u0, g.v1, c);
			} else {
				// Rotated/sheared text: map the strike bitmap through the transform.
				double l = gx + g.offX / qs, t = gy + g.offY / qs;
				double r = l + g.w / qs, b = t + g.h / qs;
				DrawList.put(a, tx(l, t), ty(l, t), g.u0, g.v0, c);
				DrawList.put(a + 20, tx(r, t), ty(r, t), g.u1, g.v0, c);
				DrawList.put(a + 40, tx(r, b), ty(r, b), g.u1, g.v1, c);
				DrawList.put(a + 60, tx(l, t), ty(l, t), g.u0, g.v0, c);
				DrawList.put(a + 80, tx(r, b), ty(r, b), g.u1, g.v1, c);
				DrawList.put(a + 100, tx(l, b), ty(l, b), g.u0, g.v1, c);
			}
		}
	}

	private void drawGlyphOutlines(Font f, int[] codes, float[] pos, int n, float x, float y) {
		GlyphVector gv = f.createGlyphVector(getFontRenderContext(), codes);
		for (int i = 0; i < n; i++) {
			gv.setGlyphPosition(i, new Point2D.Float(pos[i * 2], pos[i * 2 + 1]));
		}
		fillShape(gv.getOutline(x, y));
	}

	@Override
	public String toString() {
		return getClass().getName() + "[font=" + font + ",color=" + color + "]";
	}
}
