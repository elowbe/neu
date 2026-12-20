package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class FadeToBlackNode extends Node {
    {
        nodeDescription = "Darkens image RGB channels toward black using blackness clamped to zero through one. Zero passes through the image; one returns opaque black; intermediate values preserve source alpha.";
    }

    public FadeToBlackNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "blackness", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        
        // Set default blackness value
        getAttribute("blackness").setValue(0.0);
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Double blackness = (Double) getAttribute("blackness").getValue();

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        if (blackness == null) {
            setError("Blackness parameter is null");
            return;
        }

        // Clamp blackness value between 0 and 1
        double fadeFactor = Math.max(0.0, Math.min(1.0, blackness));

        try {
            // Create a new image of the same dimensions
            BufferedImage outputImage = new BufferedImage(
                inputImage.getWidth(), 
                inputImage.getHeight(),
                BufferedImage.TYPE_INT_ARGB
            );

            // If blackness is 0, return original image
            if (fadeFactor == 0.0) {
                getAttribute("outputImage").setValue(inputImage);
                getAttribute("error").setValue(null);
                return;
            }

            // If blackness is 1, return completely black image
            if (fadeFactor == 1.0) {
                // Create a completely black image
                for (int x = 0; x < outputImage.getWidth(); x++) {
                    for (int y = 0; y < outputImage.getHeight(); y++) {
                        outputImage.setRGB(x, y, new Color(0, 0, 0, 255).getRGB());
                    }
                }
                getAttribute("outputImage").setValue(outputImage);
                getAttribute("error").setValue(null);
                return;
            }

            // For values between 0 and 1, interpolate between original and black
            for (int x = 0; x < inputImage.getWidth(); x++) {
                for (int y = 0; y < inputImage.getHeight(); y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color color = new Color(rgb, true);
                    
                    // Blend each component with black based on fadeFactor
                    int r = (int) (color.getRed() * (1 - fadeFactor));
                    int g = (int) (color.getGreen() * (1 - fadeFactor));
                    int b = (int) (color.getBlue() * (1 - fadeFactor));
                    
                    // Preserve the alpha channel
                    int a = color.getAlpha();
                    
                    outputImage.setRGB(x, y, new Color(r, g, b, a).getRGB());
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error applying fade to black: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}