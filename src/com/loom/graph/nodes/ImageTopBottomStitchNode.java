package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageTopBottomStitchNode extends Node {
    {
        nodeDescription = "Scales two images proportionally to the greater input width and stacks topImage above bottomImage in a new ARGB canvas.";
    }

    public ImageTopBottomStitchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "topImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "bottomImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage topImage = getAttributeValueAs("topImage", BufferedImage.class);
        BufferedImage bottomImage = getAttributeValueAs("bottomImage", BufferedImage.class);

        if (topImage == null || bottomImage == null) {
            setError("Both input images are required");
            return;
        }

        try {
            // Calculate target width (use the larger of the two widths)
            int targetWidth = Math.max(topImage.getWidth(), bottomImage.getWidth());

            // Calculate new heights while maintaining aspect ratios
            int topNewHeight = calculateNewHeight(topImage.getWidth(), topImage.getHeight(), targetWidth);
            int bottomNewHeight = calculateNewHeight(bottomImage.getWidth(), bottomImage.getHeight(), targetWidth);

            // Calculate combined height
            int combinedHeight = topNewHeight + bottomNewHeight;

            // Create output image
            BufferedImage combinedImage = new BufferedImage(
                targetWidth,
                combinedHeight,
                BufferedImage.TYPE_INT_ARGB
            );

            Graphics2D g2d = combinedImage.createGraphics();

            // Enable high-quality scaling
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                               RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            // Draw top image with scaling
            g2d.drawImage(topImage, 0, 0, targetWidth, topNewHeight, null);

            // Draw bottom image with scaling
            g2d.drawImage(bottomImage, 0, topNewHeight, targetWidth, bottomNewHeight, null);

            g2d.dispose();

            setAttributeValue("outputImage", combinedImage);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error stitching images: " + e.getMessage());
        }
    }

    private int calculateNewHeight(int originalWidth, int originalHeight, int targetWidth) {
        double aspectRatio = (double) originalHeight / originalWidth;
        return (int) Math.round(targetWidth * aspectRatio);
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}


