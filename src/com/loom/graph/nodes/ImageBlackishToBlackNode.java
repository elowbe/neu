package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Sets all blackish pixels (within tolerance of black) to pure black (0,0,0).
 * 
 * For each pixel, if all RGB components are within the tolerance value of 0,
 * the pixel is set to pure black (0,0,0). Alpha channel is preserved.
 */
public class ImageBlackishToBlackNode extends Node {
    {
        nodeDescription = "Sets RGB channels to pure black when all are at or below tolerance, preserving alpha; returns a new image and the number of qualifying pixels.";
    }

    
    public ImageBlackishToBlackNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "tolerance", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "pixelsChanged", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer tolerance = getAttributeValueAs("tolerance", Integer.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }
        
        if (tolerance == null) {
            setError("Tolerance is required");
            return;
        }
        
        // Clamp tolerance to valid range (0-255)
        tolerance = Math.max(0, Math.min(255, tolerance));

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            int pixelsChanged = 0;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;

                    // Check if pixel is blackish (all components within tolerance of 0)
                    if (isBlackish(r, g, b, tolerance)) {
                        // Set to pure black (0,0,0), preserve alpha
                        int newArgb = (a << 24) | 0x000000;
                        outputImage.setRGB(x, y, newArgb);
                        pixelsChanged++;
                    } else {
                        // Keep original pixel
                        outputImage.setRGB(x, y, argb);
                    }
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("pixelsChanged", pixelsChanged);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error processing image: " + e.getMessage());
        }
    }

    /**
     * Checks if a pixel is blackish (all RGB components are within tolerance of 0).
     * 
     * @param r Red component (0-255)
     * @param g Green component (0-255)
     * @param b Blue component (0-255)
     * @param tolerance Tolerance value (0-255)
     * @return true if all components are <= tolerance
     */
    private boolean isBlackish(int r, int g, int b, int tolerance) {
        return r <= tolerance && g <= tolerance && b <= tolerance;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("pixelsChanged", 0);
        setAttributeValue("error", message);
    }
}
