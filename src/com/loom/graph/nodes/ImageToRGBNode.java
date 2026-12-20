package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageToRGBNode extends Node {
    {
        nodeDescription = "Draws an image into an opaque TYPE_INT_RGB BufferedImage, removing alpha and compositing transparency over black.";
    }

    public ImageToRGBNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Always create a NEW image in RGB format
            BufferedImage rgbImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

            Graphics2D g2d = rgbImage.createGraphics();
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            // Draw the source image onto the RGB image (alpha will be discarded)
            g2d.drawImage(inputImage, 0, 0, null);
            g2d.dispose();

            setAttributeValue("outputImage", rgbImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error converting image to RGB: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}


