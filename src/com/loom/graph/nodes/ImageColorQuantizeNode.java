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

public class ImageColorQuantizeNode extends Node {
    {
        nodeDescription = "Builds a palette of frequent source colors separated by minColorDistance and replaces image pixels with their nearest palette color, limiting the palette to numColors.";
    }

    
    public ImageColorQuantizeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "numColors", IOState.INPUT, true));
        // Minimum distance between colors in RGB space (0-441.67). Higher values ensure more distinct colors.
        // Default: 30.0 (reasonable threshold for color distinction)
        addAttribute(new Attribute(this, Double.class, "minColorDistance", IOState.INPUT, false, 30.0));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer numColors = getAttributeValueAs("numColors", Integer.class);
        Double minColorDistance = getAttributeValueAs("minColorDistance", Double.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        if (numColors == null || numColors <= 0) {
            setError("Number of colors must be a positive integer");
            return;
        }

        if (minColorDistance == null || minColorDistance < 0) {
            minColorDistance = 30.0; // Default minimum distance
        }

        try {
            // Step 1: Count color frequencies in the image
            Map<Integer, Integer> colorFrequency = new HashMap<>();
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    // Extract RGB (ignore alpha for frequency counting)
                    int rgb = argb & 0x00FFFFFF;
                    colorFrequency.put(rgb, colorFrequency.getOrDefault(rgb, 0) + 1);
                }
            }

            // Step 2: Find the N most popular colors that are sufficiently distinct
            List<Map.Entry<Integer, Integer>> colorEntries = new ArrayList<>(colorFrequency.entrySet());
            Collections.sort(colorEntries, (a, b) -> b.getValue().compareTo(a.getValue())); // Sort by frequency descending

            // Build palette ensuring colors are sufficiently distinct
            List<Integer> palette = new ArrayList<>();
            for (Map.Entry<Integer, Integer> entry : colorEntries) {
                if (palette.size() >= numColors) {
                    break; // We have enough colors
                }
                
                int candidateColor = entry.getKey();
                
                // Check if this color is sufficiently different from all colors already in palette
                boolean isDistinct = true;
                for (int existingColor : palette) {
                    double distance = calculateColorDistance(candidateColor, existingColor);
                    if (distance < minColorDistance) {
                        isDistinct = false;
                        break;
                    }
                }
                
                if (isDistinct) {
                    palette.add(candidateColor);
                }
            }
            
            // If we couldn't find enough distinct colors, add the remaining most popular ones anyway
            // (This handles cases where the image doesn't have enough distinct colors)
            if (palette.size() < numColors) {
                for (Map.Entry<Integer, Integer> entry : colorEntries) {
                    if (palette.size() >= numColors) {
                        break;
                    }
                    int candidateColor = entry.getKey();
                    if (!palette.contains(candidateColor)) {
                        palette.add(candidateColor);
                    }
                }
            }

            // Step 3: Create output image and map each pixel to closest palette color
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;

                    // Find closest color in palette
                    int closestColor = findClosestColor(r, g, b, palette);

                    // Preserve alpha channel
                    int outputArgb = (a << 24) | closestColor;
                    outputImage.setRGB(x, y, outputArgb);
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error quantizing image colors: " + e.getMessage());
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

            // Calculate Euclidean distance in RGB space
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

