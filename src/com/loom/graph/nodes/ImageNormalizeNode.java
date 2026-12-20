package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class ImageNormalizeNode extends Node {
    {
        nodeDescription = "Stretches average-RGB intensity of nonblack pixels to the full grayscale range while keeping black pixels black. Uniform or all-black inputs pass through unchanged.";
    }

    public ImageNormalizeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Find min and max intensity values, ignoring black pixels
            int minIntensity = 255;
            int maxIntensity = 0;
            boolean foundNonBlackPixel = false;

            // First pass: find min and max values, excluding black pixels
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color color = new Color(rgb);
                    
                    // Skip black pixels (RGB 0,0,0)
                    if (color.getRed() == 0 && color.getGreen() == 0 && color.getBlue() == 0) {
                        continue;
                    }
                    
                    foundNonBlackPixel = true;
                    
                    // Calculate intensity (grayscale value)
                    int intensity = (color.getRed() + color.getGreen() + color.getBlue()) / 3;
                    
                    minIntensity = Math.min(minIntensity, intensity);
                    maxIntensity = Math.max(maxIntensity, intensity);
                }
            }

            // Check if we found any non-black pixels
            if (!foundNonBlackPixel) {
                // Image contains only black pixels - return original
                getAttribute("outputImage").setValue(inputImage);
                getAttribute("error").setValue(null);
                return;
            }

            // Check if normalization is needed
            if (maxIntensity == minIntensity) {
                // All non-black pixels have the same intensity - no normalization needed
                getAttribute("outputImage").setValue(inputImage);
                getAttribute("error").setValue(null);
                return;
            }

            // Create output image
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

            // Calculate normalization range
            int range = maxIntensity - minIntensity;

            // Second pass: normalize the non-black pixels, set black pixels to new minimum
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color originalColor = new Color(rgb, true);
                    
                    // Set previously black pixels to the new minimum (0)
                    if (originalColor.getRed() == 0 && originalColor.getGreen() == 0 && originalColor.getBlue() == 0) {
                        Color minColor = new Color(0, 0, 0);
                        outputImage.setRGB(x, y, minColor.getRGB());
                        continue;
                    }
                    
                    // Calculate original intensity
                    int originalIntensity = (originalColor.getRed() + originalColor.getGreen() + originalColor.getBlue()) / 3;
                    
                    // Normalize intensity to 0-255 range
                    int normalizedIntensity = (int) (((double) (originalIntensity - minIntensity) / range) * 255);
                    
                    // Ensure we stay within bounds
                    normalizedIntensity = Math.max(0, Math.min(255, normalizedIntensity));
                    
                    // Create normalized grayscale pixel
                    Color normalizedColor = new Color(normalizedIntensity, normalizedIntensity, normalizedIntensity);
                    
                    outputImage.setRGB(x, y, normalizedColor.getRGB());
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error normalizing image: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 