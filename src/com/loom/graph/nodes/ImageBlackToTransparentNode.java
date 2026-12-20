package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageBlackToTransparentNode extends Node {
    {
        nodeDescription = "Makes pixels transparent when all RGB channels are at or below blackThreshold. Other pixels retain their alpha or become opaque according to preserveAlpha; returns the transparency-change count.";
    }

    public ImageBlackToTransparentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "blackThreshold", IOState.INPUT, false, 0));
        addAttribute(new Attribute(this, Boolean.class, "preserveAlpha", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "pixelsMadeTransparent", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer blackThreshold = getAttributeValueAs("blackThreshold", Integer.class);
        Boolean preserveAlpha = getAttributeValueAs("preserveAlpha", Boolean.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        if (blackThreshold == null) blackThreshold = 0;
        if (preserveAlpha == null) preserveAlpha = true;

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Create output image with alpha support
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            int pixelsMadeTransparent = 0;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int rgba = inputImage.getRGB(x, y);

                    // Extract color components
                    int a = (rgba >>> 24) & 0xFF;
                    int r = (rgba >>> 16) & 0xFF;
                    int g = (rgba >>> 8) & 0xFF;
                    int b = rgba & 0xFF;

                    // Check if pixel is black (or within threshold of black)
                    if (r <= blackThreshold && g <= blackThreshold && b <= blackThreshold) {
                        // Make pixel transparent
                        outputImage.setRGB(x, y, 0x00000000); // RGBA(0,0,0,0) - fully transparent
                        pixelsMadeTransparent++;
                    } else {
                        // Keep original pixel (with or without alpha)
                        if (preserveAlpha) {
                            outputImage.setRGB(x, y, rgba);
                        } else {
                            // Set alpha to 255 (fully opaque) if not preserving alpha
                            outputImage.setRGB(x, y, (0xFF << 24) | (r << 16) | (g << 8) | b);
                        }
                    }
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("pixelsMadeTransparent", pixelsMadeTransparent);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error making black pixels transparent: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("pixelsMadeTransparent", 0);
        setAttributeValue("error", message);
    }
}
