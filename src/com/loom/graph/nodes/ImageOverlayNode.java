package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageOverlayNode extends Node {
    {
        nodeDescription = "Alpha-composites a foreground image over a background. X/Y greater than one are pixel offsets; values at or below one interpolate position across the available space, with 0.5 centering the foreground.";
    }

    public ImageOverlayNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "backgroundImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "foregroundImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage backgroundImage = getAttributeValueAs("backgroundImage", BufferedImage.class);
        BufferedImage foregroundImage = getAttributeValueAs("foregroundImage", BufferedImage.class);
        Double x = getAttributeValueAs("x", Double.class);
        Double y = getAttributeValueAs("y", Double.class);

        if (backgroundImage == null || foregroundImage == null) {
            setError("Both background and foreground images are required");
            return;
        }

        if (x == null || y == null) {
            setError("X and Y coordinates are required");
            return;
        }

        // Coordinates may be normalized (0.0-1.0) or absolute (>1 treated as pixels)

        try {
            // Get background dimensions
            int backgroundWidth = backgroundImage.getWidth();
            int backgroundHeight = backgroundImage.getHeight();

            // Get foreground dimensions
            int foregroundWidth = foregroundImage.getWidth();
            int foregroundHeight = foregroundImage.getHeight();

            // Create output image with background dimensions
            BufferedImage outputImage = new BufferedImage(
                backgroundWidth,
                backgroundHeight,
                BufferedImage.TYPE_INT_ARGB
            );

            Graphics2D g2d = outputImage.createGraphics();
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                                 RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING,
                                 RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                                 RenderingHints.VALUE_ANTIALIAS_ON);

            // Draw background image
            g2d.drawImage(backgroundImage, 0, 0, null);

            // Calculate position:
            // - If x/y > 1.0, treat as absolute pixel coordinates
            // - Otherwise, treat as normalized (0.0-1.0) relative to top-left placement
            int foregroundX = (x != null && x > 1.0)
                ? (int) Math.round(x)
                : (int) Math.round((backgroundWidth - foregroundWidth) * x);
            int foregroundY = (y != null && y > 1.0)
                ? (int) Math.round(y)
                : (int) Math.round((backgroundHeight - foregroundHeight) * y);

            // Draw foreground image at calculated position
            g2d.drawImage(foregroundImage, foregroundX, foregroundY, null);

            g2d.dispose();

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error overlaying images: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
} 