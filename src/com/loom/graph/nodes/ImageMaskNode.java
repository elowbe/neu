package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class ImageMaskNode extends Node {
    {
        nodeDescription = "Multiplies source alpha by the mask's average RGB brightness, sampling the mask proportionally when dimensions differ. Preserves source RGB and returns an ARGB image.";
    }

    public ImageMaskNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "maskImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        BufferedImage maskImage = (BufferedImage) getAttribute("maskImage").getValue();

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        if (maskImage == null) {
            setError("Mask image is null");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();
            int maskWidth = maskImage.getWidth();
            int maskHeight = maskImage.getHeight();

            // Create output image with alpha channel support
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            // Process each pixel
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    // Get the original pixel color
                    int originalRGB = inputImage.getRGB(x, y);
                    Color originalColor = new Color(originalRGB, true);

                    // Get the mask pixel - scale coordinates if mask is different size
                    int maskX = (int) ((double) x / width * maskWidth);
                    int maskY = (int) ((double) y / height * maskHeight);
                    
                    // Ensure we don't go out of bounds
                    maskX = Math.min(maskX, maskWidth - 1);
                    maskY = Math.min(maskY, maskHeight - 1);
                    
                    int maskRGB = maskImage.getRGB(maskX, maskY);
                    Color maskColor = new Color(maskRGB);

                    // Calculate mask intensity (average of RGB components for grayscale)
                    double maskIntensity = (maskColor.getRed() + maskColor.getGreen() + maskColor.getBlue()) / (3.0 * 255.0);

                    // Apply mask to both RGB and alpha values
                    // White areas (maskIntensity = 1.0) keep original colors and alpha
                    // Black areas (maskIntensity = 0.0) become black and transparent (RGBA 0,0,0,0)
                    int newRed = (int) (originalColor.getRed() );
                    int newGreen = (int) (originalColor.getGreen());
                    int newBlue = (int) (originalColor.getBlue());
                    int newAlpha = (int) (originalColor.getAlpha() * maskIntensity);

                    // Create the masked pixel
                    Color outputColor = new Color(
                        newRed,
                        newGreen,
                        newBlue,
                        newAlpha
                    );

                    outputImage.setRGB(x, y, outputColor.getRGB());
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error applying mask: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 