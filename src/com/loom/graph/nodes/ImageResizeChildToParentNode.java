package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageResizeChildToParentNode extends Node {
    {
        nodeDescription = "Resizes childImage to exactly parentImage's width and height, potentially changing aspect ratio, and returns the resized image and target dimensions.";
    }

    public ImageResizeChildToParentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "parentImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "childImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "highQuality", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage parentImage = getAttributeValueAs("parentImage", BufferedImage.class);
        BufferedImage childImage = getAttributeValueAs("childImage", BufferedImage.class);
        Boolean highQuality = getAttributeValueAs("highQuality", Boolean.class);

        if (parentImage == null || childImage == null) {
            setError("Both parent and child images are required");
            return;
        }

        if (highQuality == null) highQuality = true;

        try {
            // Get dimensions from parent image
            int targetWidth = parentImage.getWidth();
            int targetHeight = parentImage.getHeight();

            // Create output image with parent dimensions
            BufferedImage outputImage = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);

            // Set up Graphics2D for drawing
            Graphics2D g2d = outputImage.createGraphics();

            // Set rendering hints based on quality setting
            if (highQuality) {
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            } else {
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            }

            // Scale child image to parent dimensions
            Image scaledChild = childImage.getScaledInstance(targetWidth, targetHeight, Image.SCALE_SMOOTH);

            // Draw the scaled child image
            g2d.drawImage(scaledChild, 0, 0, null);
            g2d.dispose();

            // Set outputs
            setAttributeValue("outputImage", outputImage);
            setAttributeValue("targetWidth", targetWidth);
            setAttributeValue("targetHeight", targetHeight);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error resizing child image to parent dimensions: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("targetWidth", null);
        setAttributeValue("targetHeight", null);
        setAttributeValue("error", message);
    }
}
