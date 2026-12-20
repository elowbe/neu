package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Conforms an image's colors to the colors present in a palette image.
 * <p>
 * The node:
 * <ul>
 *   <li>Extracts the most frequent (and optionally distinct) colors from the palette image</li>
 *   <li>Builds a palette from those colors</li>
 *   <li>Maps each pixel in the input image to the closest color in that palette (preserving alpha)</li>
 * </ul>
 */
public class ImagePaletteConformNode extends Node {
    {
        nodeDescription = "Extracts frequent distinct colors from paletteImage and maps inputImage pixels to the nearest selected palette color, with configurable palette-size and color-distance limits.";
    }


    public ImagePaletteConformNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "paletteImage", IOState.INPUT, true));
        // Maximum number of colors to extract from the palette image
        addAttribute(new Attribute(this, Integer.class, "maxPaletteColors", IOState.INPUT, false, 256));
        // Minimum distance between palette colors in RGB space (0-441.67).
        // Higher values mean more distinct palette colors. Default is fairly conservative.
        addAttribute(new Attribute(this, Double.class, "minPaletteColorDistance", IOState.INPUT, false, 20.0));

        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        BufferedImage paletteImage = getAttributeValueAs("paletteImage", BufferedImage.class);
        Integer maxPaletteColors = getAttributeValueAs("maxPaletteColors", Integer.class);
        Double minPaletteColorDistance = getAttributeValueAs("minPaletteColorDistance", Double.class);

        if (inputImage == null) {
            setError("inputImage is required");
            return;
        }

        if (paletteImage == null) {
            setError("paletteImage is required");
            return;
        }

        if (maxPaletteColors == null || maxPaletteColors <= 0) {
            maxPaletteColors = 256;
        }

        if (minPaletteColorDistance == null || minPaletteColorDistance < 0) {
            minPaletteColorDistance = 20.0;
        }

        try {
            // 1) Extract color frequencies from palette image
            Map<Integer, Integer> paletteFreq = new HashMap<>();
            int pw = paletteImage.getWidth();
            int ph = paletteImage.getHeight();

            for (int y = 0; y < ph; y++) {
                for (int x = 0; x < pw; x++) {
                    int argb = paletteImage.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    if (a == 0) {
                        // Skip fully transparent pixels for palette extraction
                        continue;
                    }
                    int rgb = argb & 0x00FFFFFF;
                    paletteFreq.put(rgb, paletteFreq.getOrDefault(rgb, 0) + 1);
                }
            }

            if (paletteFreq.isEmpty()) {
                setError("paletteImage does not contain any non-transparent pixels");
                return;
            }

            List<Map.Entry<Integer, Integer>> paletteEntries = new ArrayList<>(paletteFreq.entrySet());
            Collections.sort(paletteEntries, (a, b) -> b.getValue().compareTo(a.getValue())); // most frequent first

            // 2) Build palette, enforcing minimum distance between palette colors
            List<Integer> palette = new ArrayList<>();

            for (Map.Entry<Integer, Integer> entry : paletteEntries) {
                if (palette.size() >= maxPaletteColors) {
                    break;
                }

                int candidate = entry.getKey();

                boolean isDistinct = true;
                for (int existing : palette) {
                    double dist = calculateColorDistance(candidate, existing);
                    if (dist < minPaletteColorDistance) {
                        isDistinct = false;
                        break;
                    }
                }

                if (isDistinct) {
                    palette.add(candidate);
                }
            }

            // If no colors made it through the distinctness filter, fall back to using
            // the top maxPaletteColors colors without distance filtering.
            if (palette.isEmpty()) {
                for (Map.Entry<Integer, Integer> entry : paletteEntries) {
                    palette.add(entry.getKey());
                    if (palette.size() >= maxPaletteColors) {
                        break;
                    }
                }
            }

            // 3) Map input image pixels to nearest palette color
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;

                    // If fully transparent, keep as-is
                    if (a == 0) {
                        outputImage.setRGB(x, y, argb);
                        continue;
                    }

                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;

                    int closest = findClosestColor(r, g, b, palette);
                    int mappedArgb = (a << 24) | closest;
                    outputImage.setRGB(x, y, mappedArgb);
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error conforming image to palette: " + e.getMessage());
        }
    }

    /**
     * Calculate the Euclidean distance between two RGB colors.
     */
    private double calculateColorDistance(int color1, int color2) {
        int r1 = (color1 >>> 16) & 0xFF;
        int g1 = (color1 >>> 8) & 0xFF;
        int b1 = color1 & 0xFF;

        int r2 = (color2 >>> 16) & 0xFF;
        int g2 = (color2 >>> 8) & 0xFF;
        int b2 = color2 & 0xFF;

        return Math.sqrt(
            Math.pow(r1 - r2, 2) +
            Math.pow(g1 - g2, 2) +
            Math.pow(b1 - b2, 2)
        );
    }

    /**
     * Find the closest color in the palette to the given RGB values.
     * Uses Euclidean distance in RGB color space.
     */
    private int findClosestColor(int r, int g, int b, List<Integer> palette) {
        int closestColor = palette.get(0);
        double minDistance = Double.MAX_VALUE;

        for (int paletteColor : palette) {
            int pr = (paletteColor >>> 16) & 0xFF;
            int pg = (paletteColor >>> 8) & 0xFF;
            int pb = paletteColor & 0xFF;

            double distance = Math.sqrt(
                Math.pow(r - pr, 2) +
                Math.pow(g - pg, 2) +
                Math.pow(b - pb, 2)
            );

            if (distance < minDistance) {
                minDistance = distance;
                closestColor = paletteColor;
            }
        }

        return closestColor;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}


