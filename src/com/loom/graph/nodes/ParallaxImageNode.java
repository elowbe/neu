package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * ParallaxImageNode
 *
 * Applies a vertical parallax effect to a color image using a depth map.
 * Parallax strength is proportional to the pixel brightness of the depth map.
 * The amount of shift is derived from the vertical scroll position of the
 * provided scrollColumn Display (or any Display with a scroll vector).
 */
public class ParallaxImageNode extends Node {
    {
        nodeDescription = "Vertically displaces color-image pixels according to depth brightness and the change in a supplied Display's scroll position, then fills gaps to produce a scroll-driven parallax image.";
    }


    // Cache base scroll so we compute a stable delta from initial position
    private Float baseScrollY = null;

    public ParallaxImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "scrollColumn", IOState.INPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "output-image", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage color = (BufferedImage) getAttribute("color-image").getValue();
        BufferedImage depth = (BufferedImage) getAttribute("depth-image").getValue();
        Object scrollInput = getAttribute("scrollColumn").getValue();

        if (color == null || depth == null) {
            setAttribute("output-image", null);
            return;
        }

        int width = color.getWidth();
        int height = color.getHeight();

        // If depth map size differs, we sample within bounds using clamp
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

        float scrollY = 0f;
        if (scrollInput instanceof Display) {
            Display d = (Display) scrollInput;
            if (d.getScrollVector() != null) {
                scrollY = (float) d.getScrollVector().y;
            }
        }

        if (baseScrollY == null) {
            baseScrollY = scrollY;
        }
        float scrollDelta = scrollY - baseScrollY;

        // Map each source pixel to a destination Y based on depth brightness
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int dx = clamp(x, 0, depth.getWidth() - 1);
                int dy = clamp(y, 0, depth.getHeight() - 1);
                int depthRgb = depth.getRGB(dx, dy);
                int depthGray = new Color(depthRgb, true).getRed();
                float brightness = depthGray / 255f; // 0..1

                int colorRgb = color.getRGB(x, y);

                // Shift by brightness scaled scroll delta (invert to make near pixels counter-scroll)
                int yShift = Math.round(brightness * -scrollDelta);
                int ny = clamp(y + yShift, 0, height - 1);
                out.setRGB(x, ny, colorRgb);
            }
        }

        // Simple hole fill pass for transparent pixels
        fillMissingPixels(out);
        setAttribute("output-image", out);
    }

    private int clamp(int v, int min, int max) {
        return Math.min(max, Math.max(min, v));
    }

    private void fillMissingPixels(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int argb = img.getRGB(x, y);
                if (((argb >>> 24) & 0xFF) == 0) { // transparent
                    int up = img.getRGB(x, y - 1);
                    int down = img.getRGB(x, y + 1);
                    int left = img.getRGB(x - 1, y);
                    int right = img.getRGB(x + 1, y);
                    int chosen = chooseOpaque(up, down, left, right);
                    img.setRGB(x, y, chosen);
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
        return 0xFF000000; // fallback black
    }
}


