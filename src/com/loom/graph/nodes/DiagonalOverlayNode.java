package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Combines two images by splitting the output along the main diagonal
 * (from top-left to bottom-right). The left/bottom triangular region uses
 * the left image, and the right/top triangular region uses the right image.
 */
public class DiagonalOverlayNode extends Node {
    {
        nodeDescription = "Scales two images to the larger width and height and joins them along a diagonal from top-left to bottom-right, using the left image below the diagonal and the right image above it.";
    }

    public DiagonalOverlayNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "leftImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "rightImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage leftImage = getAttributeValueAs("leftImage", BufferedImage.class);
        BufferedImage rightImage = getAttributeValueAs("rightImage", BufferedImage.class);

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

            // Triangle for the left-side region (bottom-left triangle): A(0,0), C(w,h), D(0,h)
            Polygon leftTriangle = new Polygon(
                new int[] {0, targetWidth, 0},
                new int[] {0, targetHeight, targetHeight},
                3
            );

            // Triangle for the right-side region (top-right triangle): A(0,0), B(w,0), C(w,h)
            Polygon rightTriangle = new Polygon(
                new int[] {0, targetWidth, targetWidth},
                new int[] {0, 0, targetHeight},
                3
            );

            // Draw left image into left triangle
            g2d.setClip(leftTriangle);
            g2d.drawImage(leftImage, 0, 0, targetWidth, targetHeight, null);

            // Draw right image into right triangle
            g2d.setClip(rightTriangle);
            g2d.drawImage(rightImage, 0, 0, targetWidth, targetHeight, null);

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


