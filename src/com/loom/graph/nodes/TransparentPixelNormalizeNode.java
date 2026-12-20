package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class TransparentPixelNormalizeNode extends Node {
    {
        nodeDescription = "Sets fully transparent pixels to transparent black, clearing hidden RGB values while preserving all nontransparent pixels and their alpha.";
    }

    public TransparentPixelNormalizeNode(Graph graph) {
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
            
            // Determine if input image has alpha channel
            boolean hasAlpha = inputImage.getColorModel().hasAlpha();
            
            // Create output image with alpha channel support
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            // Process each pixel
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    int argb = inputImage.getRGB(x, y);
                    Color originalColor = new Color(argb, hasAlpha);
                    
                    // Check if pixel is transparent (alpha < 255)
                    if (hasAlpha && originalColor.getAlpha() == 0) {
                        // Set transparent pixels to RGBA 0,0,0,0
                        Color transparentBlack = new Color(0, 0, 0, 0);
                        outputImage.setRGB(x, y, transparentBlack.getRGB());
                    } else {
                        // Keep non-transparent pixels as they are
                        // If input doesn't have alpha, treat as fully opaque
                        int alpha = hasAlpha ? originalColor.getAlpha() : 255;
                        Color preservedColor = new Color(
                            originalColor.getRed(), 
                            originalColor.getGreen(), 
                            originalColor.getBlue(), 
                            alpha
                        );
                        outputImage.setRGB(x, y, preservedColor.getRGB());
                    }
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error normalizing transparent pixels: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 