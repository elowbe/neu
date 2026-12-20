package com.jinteractive.gui.neo;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * ImageMaskDisplay provides a simple mask painting UI over a base image with
 * inline controls: a radius slider, individual R/G/B sliders, and a Submit
 * button. Users can left-drag to paint solid color strokes onto the mask.
 *
 * The mask is stored at the base image resolution and rendered as a translucent
 * overlay. Submit invokes a callback with the current mask and parameters.
 */
public class ImageMaskDisplay extends Display {

	public interface SubmitCallback {
		void onSubmit(BufferedImage mask, int r, int g, int b, int radius);
	}

	private BufferedImage baseImage;
	private BufferedImage maskImage; // same size as baseImage

	private int imageAreaWidth;
	private int imageAreaHeight;
	private int controlsHeight = 150;
	private int padding = 10;

	// scaled rendering layout
	private int scaledWidth;
	private int scaledHeight;
	private int offsetX;
	private int offsetY;

	// brush/color
	private int brushRadius = 20;
	private int colorR = 0;
	private int colorG = 255;
	private int colorB = 0;

	// cached stroke for fast round-capped lines
	private BasicStroke cachedStroke;
	private int cachedStrokeRadius = -1;

	// interaction state
	private boolean painting;
	private boolean erasing;
	private Integer lastPaintX = null;
	private Integer lastPaintY = null;
	private boolean draggingRadius;
	private boolean draggingR;
	private boolean draggingG;
	private boolean draggingB;
	private boolean submitPressed;
	private boolean clearPressed;

	// callback
	public SubmitCallback submitCallback;

	public ImageMaskDisplay(GraphicsPanel panel, int imageWidth, int imageHeight, BufferedImage image) {
		super(panel, panel.getCamera(1), new Box());
		this.font = Fonts.FONT;
		this.imageAreaWidth = Math.max(64, imageWidth);
		this.imageAreaHeight = Math.max(64, imageHeight);
		setImage(image);
		bounds.size.x = this.imageAreaWidth;
		bounds.size.y = this.imageAreaHeight + controlsHeight + padding;
		calculateImageLayout();
	}

	public void setImage(BufferedImage image) {
		this.baseImage = image;
		if (baseImage != null) {
			maskImage = new BufferedImage(baseImage.getWidth(), baseImage.getHeight(), BufferedImage.TYPE_INT_ARGB);
		} else {
			maskImage = null;
		}
		calculateImageLayout();
	}

	public BufferedImage getMaskImage() {
		return maskImage;
	}

	public void setBrushRadius(int radius) {
		brushRadius = Math.max(1, radius);
		// invalidate cached stroke when radius changes
		cachedStroke = null;
	}

	public void setColor(int r, int g, int b) {
		colorR = clamp(0, r, 255);
		colorG = clamp(0, g, 255);
		colorB = clamp(0, b, 255);
	}

	private void calculateImageLayout() {
		if (baseImage == null) {
			scaledWidth = 0;
			scaledHeight = 0;
			offsetX = 0;
			offsetY = 0;
			return;
		}
		double scaleX = (double) imageAreaWidth / baseImage.getWidth();
		double scaleY = (double) imageAreaHeight / baseImage.getHeight();
		double scale = Math.min(scaleX, scaleY);
		scaledWidth = Math.max(1, (int) Math.round(baseImage.getWidth() * scale));
		scaledHeight = Math.max(1, (int) Math.round(baseImage.getHeight() * scale));
		offsetX = (imageAreaWidth - scaledWidth) / 2;
		offsetY = (imageAreaHeight - scaledHeight) / 2;
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		g2d.setFont(font);
		try {
			// background
			g2d.setColor(NeoTheme.BACKGROUND);
			g2d.fillRect(0, 0, bounds.getWidth(), bounds.getHeight());

			// image area frame
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRect(0, 0, imageAreaWidth - 1, imageAreaHeight - 1);

			// draw image and mask
			if (baseImage != null) {
				Graphics2D g = (Graphics2D) g2d.create();
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				g.drawImage(baseImage, offsetX, offsetY, scaledWidth, scaledHeight, null);
				if (maskImage != null) {
					g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.35f));
					g.drawImage(maskImage, offsetX, offsetY, scaledWidth, scaledHeight, null);
				}
				g.dispose();
			}

			// controls layout
			int controlsY = imageAreaHeight + padding;
			int sliderH = 24;
			int sliderGap = 10; // horizontal gap
			int rowGap = sliderGap + 25; // increase row spacing by 25px
			int left = padding;
			int right = bounds.getWidth() - padding;
			int contentW = right - left;

			// radius slider occupies full width
			int buttonW = 90;
			int buttonGap = 10;
			int totalButtonsW = buttonW * 2 + buttonGap;
			drawLabeledSlider(g2d, "Radius", left, controlsY, contentW - totalButtonsW, sliderH, 1, 256, brushRadius, false);
			// buttons on the right of radius row
			drawClear(g2d, right - (buttonW * 2 + buttonGap), controlsY - 2, buttonW, sliderH + 4);
			drawSubmit(g2d, right - buttonW, controlsY - 2, buttonW, sliderH + 4);

			// RGB row below
			int row2Y = controlsY + sliderH + rowGap;
			int sliderW = (contentW - 2 * sliderGap) / 3;
			drawLabeledSlider(g2d, "R", left, row2Y, sliderW, sliderH, 0, 255, colorR, true);
			drawLabeledSlider(g2d, "G", left + sliderW + sliderGap, row2Y, sliderW, sliderH, 0, 255, colorG, true);
			drawLabeledSlider(g2d, "B", left + (sliderW + sliderGap) * 2, row2Y, sliderW, sliderH, 0, 255, colorB,
					true);

			// color preview swatch
			g2d.setColor(new Color(colorR, colorG, colorB));
			g2d.fillRoundRect(right - 40, row2Y - 2, 36, sliderH + 4, 6, 6);
			g2d.setColor(NeoTheme.TEXT);
			g2d.drawRoundRect(right - 40, row2Y - 2, 36, sliderH + 4, 6, 6);
		} finally {
			g2d.setFont(saveFont);
		}
	}

	private void drawSubmit(Graphics2D g2d, int x, int y, int w, int h) {
		// cache button bounds in fields by piggybacking on submitPressed flag check
		// We recompute hover based on mouse each frame in think()
		g2d.setColor(submitPressed ? NeoTheme.ACCENT.darker() : NeoTheme.ACCENT);
		g2d.fillRoundRect(x, y, w, h, 8, 8);
		g2d.setColor(NeoTheme.ACCENT);
		g2d.drawRoundRect(x, y, w, h, 8, 8);
		String label = "Submit";
		int tx = x + (w - g2d.getFontMetrics().stringWidth(label)) / 2;
		int ty = y + (h + g2d.getFontMetrics().getAscent()) / 2 - 2;
		g2d.drawString(label, tx, ty);
	}

	private void drawClear(Graphics2D g2d, int x, int y, int w, int h) {
		g2d.setColor(clearPressed ? NeoTheme.PANEL : NeoTheme.PANEL_HOVER);
		g2d.fillRoundRect(x, y, w, h, 8, 8);
		g2d.setColor(NeoTheme.BORDER);
		g2d.drawRoundRect(x, y, w, h, 8, 8);
		String label = "Clear";
		int tx = x + (w - g2d.getFontMetrics().stringWidth(label)) / 2;
		int ty = y + (h + g2d.getFontMetrics().getAscent()) / 2 - 2;
		g2d.drawString(label, tx, ty);
	}

	// simple slider drawing and tracking rectangles
	private java.awt.Rectangle radiusRect;
	private java.awt.Rectangle rRect;
	private java.awt.Rectangle gRect;
	private java.awt.Rectangle bRect;
	private java.awt.Rectangle submitRect;
	private java.awt.Rectangle clearRect;

	private void drawLabeledSlider(Graphics2D g2d, String label, int x, int y, int w, int h, int min, int max,
			int value, boolean colorMode) {
		// background
		g2d.setColor(NeoTheme.PANEL);
		g2d.fillRoundRect(x, y, w, h, 6, 6);
		g2d.setColor(NeoTheme.BORDER);
		g2d.drawRoundRect(x, y, w, h, 6, 6);

		double t = (value - min) / (double) (max - min);
		int fill = (int) Math.round(t * w);
		if (colorMode) {
			if (label.equals("R")) g2d.setColor(new Color(200, 60, 60));
			if (label.equals("G")) g2d.setColor(new Color(60, 200, 60));
			if (label.equals("B")) g2d.setColor(new Color(60, 120, 220));
		} else {
			g2d.setColor(NeoTheme.TEXT);
		}
		g2d.fillRoundRect(x + 2, y + 2, Math.max(0, fill - 4), h - 4, 6, 6);

		// thumb
		int thumbX = x + fill;
		g2d.setColor(NeoTheme.BACKGROUND);
		g2d.fillOval(thumbX - h / 3, y + h / 6, h / 3 * 2, h / 3 * 2);
		g2d.setColor(NeoTheme.TEXT);
		g2d.setStroke(new BasicStroke(1));
		g2d.drawOval(thumbX - h / 3, y + h / 6, h / 3 * 2, h / 3 * 2);

		// label and value
		g2d.setColor(NeoTheme.TEXT);
		String text = label + ": " + value;
		g2d.drawString(text, x + 4, y - 4);

		java.awt.Rectangle rect = new java.awt.Rectangle(x, y, w, h);
		if (label.equals("Radius")) {
			radiusRect = rect;
		} else if (label.equals("R")) {
			rRect = rect;
		} else if (label.equals("G")) {
			gRect = rect;
		} else if (label.equals("B")) {
			bRect = rect;
		}

		// compute button rects for hit test
		int controlsY = imageAreaHeight + padding;
		int buttonW = 90;
		int buttonGap = 10;
		clearRect = new java.awt.Rectangle(bounds.getWidth() - padding - (buttonW * 2 + buttonGap), controlsY - 2, buttonW, h + 4);
		submitRect = new java.awt.Rectangle(bounds.getWidth() - padding - buttonW, controlsY - 2, buttonW, h + 4);
	}

	@Override
	public void think(Float delta) {
		// change cursor when hovering controls
		if (isHovered() && isEnabled()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}

		// continuous painting when dragging
		if (painting && baseImage != null && maskImage != null) {
			Vector2D m = getCamera().getWorldMouse();
			int lx = (int) (m.x - bounds.getX()) - offsetX;
			int ly = (int) (m.y - bounds.getY()) - offsetY;
			if (lx >= 0 && ly >= 0 && lx < scaledWidth && ly < scaledHeight) {
				int ix = (int) Math.round(lx * (double) baseImage.getWidth() / scaledWidth);
				int iy = (int) Math.round(ly * (double) baseImage.getHeight() / scaledHeight);
				paintAt(ix, iy);
			}
		}

		// slider dragging
		if (draggingRadius || draggingR || draggingG || draggingB) {
			Vector2D m = getCamera().getWorldMouse();
			int mx = (int) (m.x - bounds.getX());
			int my = (int) (m.y - bounds.getY());
			if (draggingRadius && radiusRect != null) {
				brushRadius = (int) mapToSlider(mx, my, radiusRect, 1, 256);
			}
			if (draggingR && rRect != null) {
				colorR = (int) mapToSlider(mx, my, rRect, 0, 255);
			}
			if (draggingG && gRect != null) {
				colorG = (int) mapToSlider(mx, my, gRect, 0, 255);
			}
			if (draggingB && bRect != null) {
				colorB = (int) mapToSlider(mx, my, bRect, 0, 255);
			}
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isEnabled()) return;
		int mx = (int) (mouse.x - bounds.getX());
		int my = (int) (mouse.y - bounds.getY());
		if (button == ButtonType.LEFT) {
			// sliders first (so clicking on thumb doesn't start painting)
			if (radiusRect != null && radiusRect.contains(mx, my)) {
				draggingRadius = true;
				brushRadius = (int) mapToSlider(mx, my, radiusRect, 1, 256);
				return;
			}
			if (rRect != null && rRect.contains(mx, my)) {
				draggingR = true;
				colorR = (int) mapToSlider(mx, my, rRect, 0, 255);
				return;
			}
			if (gRect != null && gRect.contains(mx, my)) {
				draggingG = true;
				colorG = (int) mapToSlider(mx, my, gRect, 0, 255);
				return;
			}
			if (bRect != null && bRect.contains(mx, my)) {
				draggingB = true;
				colorB = (int) mapToSlider(mx, my, bRect, 0, 255);
				return;
			}

			// clear
			if (clearRect != null && clearRect.contains(mx, my)) {
				clearPressed = true;
				return;
			}

			// submit
			if (submitRect != null && submitRect.contains(mx, my)) {
				submitPressed = true;
				return;
			}

			// painting area
			if (mx >= offsetX && my >= offsetY && mx < offsetX + scaledWidth && my < offsetY + scaledHeight) {
				painting = true;
				erasing = false;
				lastPaintX = null;
				lastPaintY = null;
			}
		} else if (button == ButtonType.RIGHT) {
			// start erasing in painting area
			if (mx >= offsetX && my >= offsetY && mx < offsetX + scaledWidth && my < offsetY + scaledHeight) {
				painting = true;
				erasing = true;
				lastPaintX = null;
				lastPaintY = null;
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			painting = false;
			lastPaintX = null;
			lastPaintY = null;
			draggingRadius = draggingR = draggingG = draggingB = false;
			int mx = (int) (mouse.x - bounds.getX());
			int my = (int) (mouse.y - bounds.getY());
			if (clearPressed) {
				boolean fire = clearRect != null && clearRect.contains(mx, my);
				clearPressed = false;
				if (fire) {
					clearMaskImage();
				}
			}
			if (submitPressed) {
				boolean fire = submitRect != null && submitRect.contains(mx, my);
				submitPressed = false;
				if (fire && submitCallback != null) {
					submitCallback.onSubmit(maskImage, colorR, colorG, colorB, brushRadius);
				}
			}
		} else if (button == ButtonType.RIGHT) {
			painting = false;
			erasing = false;
			lastPaintX = null;
			lastPaintY = null;
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// quick radius change when scrolling over image
		int mx = (int) (mouse.x - bounds.getX());
		int my = (int) (mouse.y - bounds.getY());
		if (mx >= 0 && my >= 0 && mx < imageAreaWidth && my < imageAreaHeight) {
			brushRadius = clamp(1, brushRadius + (amount > 0 ? 1 : -1) * 2, 256);
		}
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	private void paintAt(int ix, int iy) {
		if (maskImage == null) return;
		Graphics2D g = maskImage.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		// prepare round-capped stroke (cached per radius)
		if (cachedStroke == null || cachedStrokeRadius != brushRadius) {
			cachedStroke = new BasicStroke(brushRadius * 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
			cachedStrokeRadius = brushRadius;
		}
		if (lastPaintX == null || lastPaintY == null) {
			// single dab
			if (erasing) {
				g.setComposite(AlphaComposite.Clear);
			} else {
				g.setComposite(AlphaComposite.SrcOver);
				g.setColor(new Color(colorR, colorG, colorB, 255));
			}
			g.fillOval(ix - brushRadius, iy - brushRadius, brushRadius * 2, brushRadius * 2);
		} else {
			g.setStroke(cachedStroke);
			if (erasing) {
				g.setComposite(AlphaComposite.Clear);
			} else {
				g.setComposite(AlphaComposite.SrcOver);
				g.setColor(new Color(colorR, colorG, colorB, 255));
			}
			g.drawLine(lastPaintX, lastPaintY, ix, iy);
		}
		g.dispose();
		lastPaintX = ix;
		lastPaintY = iy;
	}

	private void clearMaskImage() {
		if (maskImage == null) return;
		Graphics2D g = maskImage.createGraphics();
		g.setComposite(AlphaComposite.Clear);
		g.fillRect(0, 0, maskImage.getWidth(), maskImage.getHeight());
		g.dispose();
	}

	private double mapToSlider(int mx, int my, java.awt.Rectangle rect, int min, int max) {
		double t = (mx - rect.x) / (double) Math.max(1, rect.width);
		t = Math.max(0, Math.min(1, t));
		return min + t * (max - min);
	}

	public int clamp(int lo, int v, int hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub
		
	}
}
