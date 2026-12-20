package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Splits a tall, vertical comic strip image into panels using bands of
 * horizontal whitespace as separators. A row is considered whitespace when
 * all of its visible pixels are white within the configured threshold.
 *
 * Inputs
 *  - inputImage (BufferedImage, required)
 *  - whiteThreshold (Integer, optional; default 250) — RGB components must be
 *    >= threshold to be considered white. Fully transparent pixels are treated
 *    as white.
 *  - minWhitespaceHeight (Integer, optional; default 24) — minimum number of
 *    consecutive white rows to count as a separator between panels.
 *  - cropMargin (Integer, optional; default 0) — extra pixels to include around
 *    tightly cropped panels (clamped to image bounds).
 *
 * Outputs
 *  - panelImages (ArrayList<BufferedImage>) — vertically cropped color panels (full width)
 *  - whitespaceImages (ArrayList<BufferedImage>) — the whitespace bands that
 *    were used as separators (not cropped horizontally)
 *  - panelCount (Integer)
 *  - whitespaceCount (Integer)
 *  - error (String)
 */
public class ImageStripSplitterNode extends Node {
    {
        nodeDescription = "Splits a tall image at sufficiently long near-white horizontal bands, returning cropped panel images and whitespace images with counts; supports white threshold, minimum band height, and crop margins.";
    }


    public ImageStripSplitterNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "whiteThreshold", IOState.INPUT, false, 250));
        addAttribute(new Attribute(this, Integer.class, "minWhitespaceHeight", IOState.INPUT, false, 24));
        addAttribute(new Attribute(this, Integer.class, "cropMargin", IOState.INPUT, false, 0));

        addAttribute(new Attribute(this, ArrayList.class, "panelImages", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, ArrayList.class, "whitespaceImages", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "panelCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "whitespaceCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage input = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer threshold = getAttributeValueAs("whiteThreshold", Integer.class);
        Integer minWhite = getAttributeValueAs("minWhitespaceHeight", Integer.class);
        Integer margin = getAttributeValueAs("cropMargin", Integer.class);

        if (input == null) {
            setError("Input image is required");
            return;
        }

        if (threshold == null) threshold = 250;
        if (minWhite == null) minWhite = 24;
        if (margin == null) margin = 0;

        try {
            final int width = input.getWidth();
            final int height = input.getHeight();

            // Identify white rows
            boolean[] whiteRow = new boolean[height];
            for (int y = 0; y < height; y++) {
                whiteRow[y] = isWhiteRow(input, y, threshold);
            }

            // Find whitespace bands (separators)
            ArrayList<int[]> whitespaceBands = new ArrayList<int[]>(); // [startY, endY]
            int y = 0;
            while (y < height) {
                if (whiteRow[y]) {
                    int start = y;
                    while (y < height && whiteRow[y]) y++;
                    int end = y - 1;
                    if ((end - start + 1) >= minWhite) {
                        whitespaceBands.add(new int[] { start, end });
                    }
                } else {
                    y++;
                }
            }

            // Build panel bands between whitespace separators
            ArrayList<int[]> panelBands = new ArrayList<int[]>();
            int top = 0;
            for (int i = 0; i < whitespaceBands.size(); i++) {
                int[] band = whitespaceBands.get(i);
                int bottom = band[0] - 1;
                if (bottom >= top) {
                    panelBands.add(new int[] { top, bottom });
                }
                top = band[1] + 1;
            }
            if (top <= height - 1) {
                panelBands.add(new int[] { top, height - 1 });
            }

            // Produce whitespace images
            ArrayList<BufferedImage> whitespaceImages = new ArrayList<BufferedImage>();
            for (int[] band : whitespaceBands) {
                int bandH = band[1] - band[0] + 1;
                if (bandH <= 0) continue;
                whitespaceImages.add(copySubImage(input, 0, band[0], width, bandH));
            }

            // Produce tightly cropped panel images
            ArrayList<BufferedImage> panelImages = new ArrayList<BufferedImage>();
            for (int[] band : panelBands) {
                int startY = band[0];
                int endY = band[1];
                // Trim any small white at top/bottom inside the band
                while (startY <= endY && whiteRow[startY]) startY++;
                while (endY >= startY && whiteRow[endY]) endY--;

                int bandH = endY - startY + 1;
                if (bandH <= 0) continue; // skip empty

                // Determine left/right crop by scanning for first/last non-white pixel
                int minX = 0;
                int maxX = width - 1;

                // left
                leftLoop:
                for (int x = 0; x < width; x++) {
                    for (int yy = startY; yy <= endY; yy++) {
                        if (!isWhitePixel(input.getRGB(x, yy), threshold)) {
                            minX = x;
                            break leftLoop;
                        }
                    }
                }
                // right
                rightLoop:
                for (int x = width - 1; x >= minX; x--) {
                    for (int yy = startY; yy <= endY; yy++) {
                        if (!isWhitePixel(input.getRGB(x, yy), threshold)) {
                            maxX = x;
                            break rightLoop;
                        }
                    }
                }

                // Apply vertical margin only; keep full original width
                int cx = 0;
                int cy = Math.max(0, startY - margin);
                int cw = width;
                int ch = Math.min(height - cy, (endY - startY + 1) + margin * 2);

                if (cw > 0 && ch > 0) {
                    panelImages.add(copySubImage(input, cx, cy, cw, ch));
                }
            }

            setAttributeValue("panelImages", panelImages);
            setAttributeValue("whitespaceImages", whitespaceImages);
            setAttributeValue("panelCount", panelImages.size());
            setAttributeValue("whitespaceCount", whitespaceImages.size());
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error splitting image: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("panelImages", null);
        setAttributeValue("whitespaceImages", null);
        setAttributeValue("panelCount", 0);
        setAttributeValue("whitespaceCount", 0);
        setAttributeValue("error", message);
    }

    private boolean isWhiteRow(BufferedImage img, int y, int threshold) {
        final int w = img.getWidth();
        for (int x = 0; x < w; x++) {
            if (!isWhitePixel(img.getRGB(x, y), threshold)) {
                return false;
            }
        }
        return true;
    }

    private boolean isWhitePixel(int argb, int threshold) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        // Fully transparent counts as white background
        if (a == 0) return true;
        return r >= threshold && g >= threshold && b >= threshold;
    }

    private BufferedImage copySubImage(BufferedImage src, int x, int y, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = out.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.drawImage(src.getSubimage(x, y, w, h), 0, 0, null);
        g2d.dispose();
        return out;
    }
}


