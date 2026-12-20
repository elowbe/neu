package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class BinaryMaskNode extends Node {
    {
        nodeDescription = "Converts black or fully transparent pixels to transparent black and every other pixel to opaque white, producing an ARGB binary mask.";
    }

    public BinaryMaskNode(Graph graph) {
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
                    int rgb = inputImage.getRGB(x, y);
                    Color originalColor = new Color(rgb, hasAlpha);
                    
                    boolean isBlack = (originalColor.getRed() == 0 && 
                                     originalColor.getGreen() == 0 && 
                                     originalColor.getBlue() == 0);
                    
                    boolean isTransparent = hasAlpha && (originalColor.getAlpha() == 0);
                    
                    if (isBlack || isTransparent) {
                        // Set to completely transparent black (RGBA 0,0,0,0)
                        Color transparentBlack = new Color(0, 0, 0, 0);
                        outputImage.setRGB(x, y, transparentBlack.getRGB());
                    } else {
                        // Convert non-black, non-transparent pixels to opaque white
                        Color opaqueWhite = new Color(255, 255, 255, 255);
                        outputImage.setRGB(x, y, opaqueWhite.getRGB());
                    }
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error creating binary mask: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 