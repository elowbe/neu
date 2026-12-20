package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class DepthThresholdNode extends Node {
    {
        nodeDescription = "Converts the image to average-RGB grayscale and replaces intensities below threshold with replacementBrightness. Both parameters range from zero to one; output is opaque grayscale.";
    }

    public DepthThresholdNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "threshold", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "replacementBrightness", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Double threshold = (Double) getAttribute("threshold").getValue();
        Double replacementBrightness = (Double) getAttribute("replacementBrightness").getValue();

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        if (threshold == null) {
            setError("Threshold value is null");
            return;
        }

        if (replacementBrightness == null) {
            setError("Replacement brightness value is null");
            return;
        }

        // Validate threshold range (0.0-1.0)
        if (threshold < 0.0 || threshold > 1.0) {
            setError("Threshold must be between 0.0 and 1.0");
            return;
        }

        // Validate replacement brightness range (0.0-1.0)
        if (replacementBrightness < 0.0 || replacementBrightness > 1.0) {
            setError("Replacement brightness must be between 0.0 and 1.0");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Convert threshold and replacement from 0.0-1.0 to 0-255 range
            int thresholdValue = (int) (threshold * 255);
            int replacementValue = (int) (replacementBrightness * 255);

            // Create output image
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

            // Process each pixel
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color originalColor = new Color(rgb);
                    
                    // Calculate intensity (grayscale value)
                    int intensity = (originalColor.getRed() + originalColor.getGreen() + originalColor.getBlue()) / 3;
                    
                    int newIntensity;
                    if (intensity < thresholdValue) {
                        // Pixel is under threshold - replace with replacement brightness
                        newIntensity = replacementValue;
                    } else {
                        // Pixel is above threshold - keep original intensity
                        newIntensity = intensity;
                    }
                    
                    // Ensure we stay within bounds
                    newIntensity = Math.max(0, Math.min(255, newIntensity));
                    
                    // Create new grayscale pixel
                    Color newColor = new Color(newIntensity, newIntensity, newIntensity);
                    outputImage.setRGB(x, y, newColor.getRGB());
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error processing depth threshold: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 