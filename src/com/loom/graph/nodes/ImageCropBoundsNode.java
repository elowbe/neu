package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

public class ImageCropBoundsNode extends Node {
    {
        nodeDescription = "Finds the bounding rectangle of pixels with alpha greater than tolerance and returns its coordinates, size, and hasContent flag. Empty images return original bounds with hasContent=false.";
    }

    public ImageCropBoundsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "tolerance", IOState.INPUT, false)); // Optional: alpha tolerance (0-255)

        // Crop bounds outputs
        addAttribute(new Attribute(this, Integer.class, "x", IOState.OUTPUT, false)); // Left edge of crop box
        addAttribute(new Attribute(this, Integer.class, "y", IOState.OUTPUT, false)); // Top edge of crop box
        addAttribute(new Attribute(this, Integer.class, "width", IOState.OUTPUT, false)); // Width of crop box
        addAttribute(new Attribute(this, Integer.class, "height", IOState.OUTPUT, false)); // Height of crop box

        // Additional useful outputs
        addAttribute(new Attribute(this, Boolean.class, "hasContent", IOState.OUTPUT, false)); // Whether content was found
        addAttribute(new Attribute(this, Integer.class, "originalWidth", IOState.OUTPUT, false)); // Original image width
        addAttribute(new Attribute(this, Integer.class, "originalHeight", IOState.OUTPUT, false)); // Original image height
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer tolerance = getAttributeValueAs("tolerance", Integer.class);

        // Default tolerance of 0 (completely transparent)
        if (tolerance == null) {
            tolerance = 0;
        }

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        if (tolerance < 0 || tolerance > 255) {
            setError("Tolerance must be between 0 and 255");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Find the bounds of non-transparent pixels
            int minX = width;
            int minY = height;
            int maxX = 0;
            int maxY = 0;
            boolean foundContent = false;

            // Scan the entire image to find content bounds
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int pixel = inputImage.getRGB(x, y);
                    int alpha = (pixel >> 24) & 0xff;

                    // Consider pixel as content if alpha is above tolerance
                    if (alpha > tolerance) {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                        foundContent = true;
                    }
                }
            }

            if (!foundContent) {
                // No content found - return original image bounds
                setAttributeValue("x", 0);
                setAttributeValue("y", 0);
                setAttributeValue("width", width);
                setAttributeValue("height", height);
                setAttributeValue("hasContent", false);
                setAttributeValue("originalWidth", width);
                setAttributeValue("originalHeight", height);
                setAttributeValue("error", null);
                return;
            }

            // Calculate crop bounds
            int cropX = minX;
            int cropY = minY;
            int cropWidth = maxX - minX + 1;
            int cropHeight = maxY - minY + 1;

            // Set outputs
            setAttributeValue("x", cropX);
            setAttributeValue("y", cropY);
            setAttributeValue("width", cropWidth);
            setAttributeValue("height", cropHeight);
            setAttributeValue("hasContent", true);
            setAttributeValue("originalWidth", width);
            setAttributeValue("originalHeight", height);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error detecting crop bounds: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        setAttributeValue("x", null);
        setAttributeValue("y", null);
        setAttributeValue("width", null);
        setAttributeValue("height", null);
        setAttributeValue("hasContent", null);
        setAttributeValue("originalWidth", null);
        setAttributeValue("originalHeight", null);
        setAttributeValue("error", errorMessage);
    }
}
