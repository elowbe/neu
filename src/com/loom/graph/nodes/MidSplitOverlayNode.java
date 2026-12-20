package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Overlays two images split at the center, either vertically or horizontally.
 *
 * Orientation rules:
 * - VERTICAL (default): left half from leftImage, right half from rightImage
 * - HORIZONTAL: top half from leftImage, bottom half from rightImage
 */
public class MidSplitOverlayNode extends Node {
    {
        nodeDescription = "Scales two images to a common maximum-sized canvas and combines their left/right halves for VERTICAL orientation or top/bottom halves otherwise.";
    }

    public MidSplitOverlayNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "leftImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "rightImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "orientation", IOState.INPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));

        setAttributeValue("orientation", "VERTICAL");
    }

    @Override
    public void execute() {
        BufferedImage leftImage = getAttributeValueAs("leftImage", BufferedImage.class);
        BufferedImage rightImage = getAttributeValueAs("rightImage", BufferedImage.class);
        String orientation = getAttributeValueAs("orientation", String.class);

        if (leftImage == null || rightImage == null) {
            setError("Both input images are required");
            return;
        }

        try {
            int targetWidth = Math.max(leftImage.getWidth(), rightImage.getWidth());
            int targetHeight = Math.max(leftImage.getHeight(), rightImage.getHeight());

            BufferedImage combinedImage = new BufferedImage(
                targetWidth,
                targetHeight,
                BufferedImage.TYPE_INT_ARGB
            );

            Graphics2D g2d = combinedImage.createGraphics();
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            boolean vertical = orientation == null
                    || orientation.equalsIgnoreCase("VERTICAL")
                    || orientation.equalsIgnoreCase("V");

            if (vertical) {
                int halfW = targetWidth / 2;

                // Left half → leftImage
                g2d.setClip(0, 0, halfW, targetHeight);
                g2d.drawImage(leftImage, 0, 0, targetWidth, targetHeight, null);

                // Right half → rightImage
                g2d.setClip(halfW, 0, targetWidth - halfW, targetHeight);
                g2d.drawImage(rightImage, 0, 0, targetWidth, targetHeight, null);
            } else {
                int halfH = targetHeight / 2;

                // Top half → leftImage
                g2d.setClip(0, 0, targetWidth, halfH);
                g2d.drawImage(leftImage, 0, 0, targetWidth, targetHeight, null);

                // Bottom half → rightImage
                g2d.setClip(0, halfH, targetWidth, targetHeight - halfH);
                g2d.drawImage(rightImage, 0, 0, targetWidth, targetHeight, null);
            }

            g2d.dispose();

            setAttributeValue("outputImage", combinedImage);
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


