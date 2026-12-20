package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * ParallaxImageDisplay
 *
 * Renders a color image with a vertical parallax offset based on a depth map
 * and the vertical scroll of an external Display (typically a Column).
 * The parallax shift is proportional to depth brightness per pixel.
 */
public class ParallaxImageDisplay extends Display {

    private BufferedImage colorImage;
    private BufferedImage depthImage;
    private Display scrollDisplay;

    private BufferedImage composited;
    private Float baseScrollY = null;
    private Float lastAppliedDelta = null;
    private boolean dirty = true;

    public ParallaxImageDisplay(GraphicsPanel panel, BufferedImage color, BufferedImage depth, Display scrollDisplay) {
        super(panel, panel.getCamera(2), new Box(0, 0, 1, 1));
        this.colorImage = color;
        this.depthImage = depth;
        this.scrollDisplay = scrollDisplay;
        focusable = false;
        movable = false;
        clipBounds = true;
        updateSize();
    }

    public void setImages(BufferedImage color, BufferedImage depth) {
        this.colorImage = color;
        this.depthImage = depth;
        markDirty();
        updateSize();
    }

    public void setScrollDisplay(Display d) {
        this.scrollDisplay = d;
        markDirty();
    }

    private void markDirty() {
        dirty = true;
    }

    private void updateSize() {
        int w = 1;
        int h = 1;
        if (colorImage != null) {
            w = colorImage.getWidth();
            h = colorImage.getHeight();
        }
        bounds.size.x = w;
        bounds.size.y = h;
    }

    @Override
    public void draw(Graphics2D g2d) {
        g2d.setFont(new Font("Dialog", Font.PLAIN, 12));
		if (colorImage == null || depthImage == null) {
			g2d.setColor(NeoTheme.PANEL);
            g2d.fillRect(0, 0, bounds.getWidth(), bounds.getHeight());
			g2d.setColor(NeoTheme.MUTED);
			g2d.drawString("Parallax: awaiting color/depth images", 8, 18);
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(0, 0, bounds.getWidth() - 1, bounds.getHeight() - 1, 12, 12);
			return;
		}

        float scrollY = 0;
        if (scrollDisplay != null && scrollDisplay.getScrollVector() != null) {
        	Vector2D centerDiffs = scrollDisplay.bounds.getCenter().sub( bounds.getCenter()).getUnitVector();
            scrollY = (float)(centerDiffs.y * scrollDisplay.getScrollVector().y);
        }
       // scrollY = Math.max(-10f, scrollY);
       // scrollY = Math.min(10f, scrollY);
        if (baseScrollY == null) {
            baseScrollY = scrollY;
        }
        float delta = scrollY - baseScrollY;

        if (dirty || lastAppliedDelta == null || Math.abs(delta - lastAppliedDelta) > 0.5f) {
            rebuildComposite(delta);
            lastAppliedDelta = delta;
            dirty = false;
        }

		if (composited != null) {
			g2d.drawImage(composited, 0, 0, bounds.getWidth(), bounds.getHeight(), null);
		}
		g2d.setColor(isFocused() ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.drawRoundRect(0, 0, bounds.getWidth() - 1, bounds.getHeight() - 1, 12, 12);
	}

    private void rebuildComposite(float scrollDelta) {
        if (colorImage == null || depthImage == null)
            return;
        int w = colorImage.getWidth();
        int h = colorImage.getHeight();
        if (composited == null || composited.getWidth() != w || composited.getHeight() != h) {
            composited = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        }

        // clear
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                composited.setRGB(x, y, 0x00000000);
            }
        }

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int dx = 0;
                int dy = clamp(y, 0, depthImage.getHeight() - 1);
                int depthRgb = depthImage.getRGB(dx, dy);
                int depthGray = (depthRgb >> 16) & 0xFF; // red channel
                float brightness = 1f - (depthGray / 255f) ;
                int src = colorImage.getRGB(x, y);
                int yShift = Math.round(brightness * -scrollDelta);
                int ny = clamp(y + yShift, 0, h - 1);
                composited.setRGB(x, ny, src);
            }
        }

        // simple hole filling pass
        fillHoles(composited);
    }

    public int clamp(int v, int min, int max) {
        return Math.min(max, Math.max(min, v));
    }

    private void fillHoles(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int c = img.getRGB(x, y);
                if (((c >>> 24) & 0xFF) == 0) {
                    int up = img.getRGB(x, y - 1);
                    int dn = img.getRGB(x, y + 1);
                    int lf = img.getRGB(x - 1, y);
                    int rt = img.getRGB(x + 1, y);
                    int repl = chooseOpaque(up, dn, lf, rt);
                    img.setRGB(x, y, repl);
                }
            }
        }
    }

    private int chooseOpaque(int... colors) {
        for (int c : colors) {
            if (((c >>> 24) & 0xFF) != 0) {
                return c;
            }
        }
        return 0xFF000000;
    }

    @Override
    public void think(Float delta) {
        // keep position near cursor with small offset so it feels like a floating preview
        Vector2D mouse = getCamera().getWorldMouse();
        bounds.position.x = mouse.x + 15;
        bounds.position.y = mouse.y;
    }

    @Override
    public void onFocus() {
    }

    @Override
    public void onMouseDown(Vector2D mouse, com.jinteractive.main.ButtonType button) {
    }

    @Override
    public void onMouseUp(Vector2D mouse, com.jinteractive.main.ButtonType button) {
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
    }
}
