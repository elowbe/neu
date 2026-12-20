package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;
@Deprecated
public class HeightmapDetailEnhancementNode extends Node {
    {
        nodeDescription = "Legacy heightmap filter that enhances local depth detail over multiple passes using a neighborhood radius, difference threshold, and enhancement strength.";
    }

    public HeightmapDetailEnhancementNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputHeightmap", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "enhancementStrength", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "threshold", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "numberOfPasses", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "radius", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputHeightmap", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputHeightmap = (BufferedImage) getAttribute("inputHeightmap").getValue();
        double enhancementStrength = Double.valueOf(getAttribute("enhancementStrength").getValue().toString());
        double threshold = Double.valueOf(getAttribute("threshold").getValue().toString());
        int numberOfPasses = Integer.valueOf(getAttribute("numberOfPasses").getValue().toString());
        int radius = Integer.valueOf(getAttribute("radius").getValue().toString());

        if (inputHeightmap == null) {
            setError("Input heightmap is null");
            return;
        }

        if (enhancementStrength <= 0) {
            setError("Enhancement strength must be greater than 0");
            return;
        }

        if (threshold <= 0 || threshold >= 1) {
            setError("Threshold must be between 0 and 1");
            return;
        }

        if (numberOfPasses < 1) {
            setError("Number of passes must be at least 1");
            return;
        }

        if (radius < 1) {
            setError("Radius must be at least 1");
            return;
        }

        try {
            BufferedImage outputHeightmap = enhanceHeightmapDetails(inputHeightmap, enhancementStrength, threshold, numberOfPasses, radius);
            getAttribute("outputHeightmap").setValue(outputHeightmap);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error enhancing heightmap details: " + e.getMessage());
        }
    }

    private BufferedImage enhanceHeightmapDetails(BufferedImage input, double strength, double threshold, int numberOfPasses, int radius) {
        BufferedImage currentImage = copyImage(input);
        
        // Apply enhancement for the specified number of passes
        for (int pass = 0; pass < numberOfPasses; pass++) {
            currentImage = applySinglePass(currentImage, strength, threshold, radius);
        }
        
        return currentImage;
    }

    private BufferedImage applySinglePass(BufferedImage input, double strength, double threshold, int radius) {
        int width = input.getWidth();
        int height = input.getHeight();
        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        // First pass: calculate local variations for all pixels
        double[][] localVariations = new double[width][height];
        
        for (int y = radius; y < height - radius; y++) {
            for (int x = radius; x < width - radius; x++) {
                localVariations[x][y] = calculateLocalVariation(input, x, y, radius);
            }
        }

        // Second pass: apply adaptive enhancement
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (x < radius || y < radius || x >= width - radius || y >= height - radius) {
                    // Copy border pixels unchanged
                    output.setRGB(x, y, input.getRGB(x, y));
                } else {
                    int enhancedPixel = enhancePixel(input, x, y, localVariations[x][y], strength, threshold, radius);
                    output.setRGB(x, y, enhancedPixel);
                }
            }
        }

        return output;
    }

    private BufferedImage copyImage(BufferedImage original) {
        BufferedImage copy = new BufferedImage(original.getWidth(), original.getHeight(), original.getType());
        for (int y = 0; y < original.getHeight(); y++) {
            for (int x = 0; x < original.getWidth(); x++) {
                copy.setRGB(x, y, original.getRGB(x, y));
            }
        }
        return copy;
    }

    private double calculateLocalVariation(BufferedImage image, int x, int y, int radius) {
        // Get the center pixel value (height)
        int centerRGB = image.getRGB(x, y);
        double centerHeight = new Color(centerRGB).getRed() / 255.0; // Using red channel as height

        // Calculate neighborhood size
        int neighborhoodSize = (2 * radius + 1) * (2 * radius + 1);
        double totalVariation = 0;
        int neighborCount = 0;
        
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (dx == 0 && dy == 0) continue; // Skip center pixel
                
                int nx = x + dx;
                int ny = y + dy;
                
                // Bounds check
                if (nx >= 0 && nx < image.getWidth() && ny >= 0 && ny < image.getHeight()) {
                    double neighborHeight = new Color(image.getRGB(nx, ny)).getRed() / 255.0;
                    totalVariation += Math.abs(centerHeight - neighborHeight);
                    neighborCount++;
                }
            }
        }
        
        return neighborCount > 0 ? totalVariation / neighborCount : 0.0; // Average variation
    }

    private int enhancePixel(BufferedImage image, int x, int y, double localVariation, double strength, double threshold, int radius) {
        int originalRGB = image.getRGB(x, y);
        Color originalColor = new Color(originalRGB);
        double originalHeight = originalColor.getRed() / 255.0;

        double enhancementFactor;
        
        if (localVariation < threshold) {
            // Low variation area (subtle details) - increase contrast
            enhancementFactor = 1.0 + (strength * (threshold - localVariation) / threshold);
        } else {
            // High variation area (major features) - decrease contrast
            double excessVariation = localVariation - threshold;
            double maxExcessVariation = 1.0 - threshold;
            enhancementFactor = 1.0 - (strength * 0.5 * (excessVariation / maxExcessVariation));
            enhancementFactor = Math.max(0.1, enhancementFactor); // Prevent complete flattening
        }

        // Apply local contrast enhancement
        double enhancedHeight = enhanceLocalContrast(image, x, y, originalHeight, enhancementFactor, radius);
        
        // Clamp to valid range
        enhancedHeight = Math.max(0.0, Math.min(1.0, enhancedHeight));
        
        int newGrayValue = (int) (enhancedHeight * 255);
        return new Color(newGrayValue, newGrayValue, newGrayValue).getRGB();
    }

    private double enhanceLocalContrast(BufferedImage image, int x, int y, double centerHeight, double factor, int radius) {
        // Calculate local average height using configurable radius neighborhood
        double localAverage = 0;
        int count = 0;
        
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                int nx = x + dx;
                int ny = y + dy;
                if (nx >= 0 && nx < image.getWidth() && ny >= 0 && ny < image.getHeight()) {
                    localAverage += new Color(image.getRGB(nx, ny)).getRed() / 255.0;
                    count++;
                }
            }
        }
        localAverage /= count;

        // Apply contrast enhancement relative to local average
        double deviation = centerHeight - localAverage;
        double enhancedHeight = localAverage + (deviation * factor);
        
        return enhancedHeight;
    }

    private void setError(String errorMessage) {
        getAttribute("outputHeightmap").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 