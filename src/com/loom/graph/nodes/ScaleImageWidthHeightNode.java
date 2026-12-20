package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

public class ScaleImageWidthHeightNode extends Node {
    {
        nodeDescription = "Resizes an image with independent widthScale and heightScale factors using bilinear interpolation, allowing aspect-ratio changes.";
    }


    public ScaleImageWidthHeightNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));

        // Scale factor inputs (multipliers)
        addAttribute(new Attribute(this, Double.class, "widthScale", IOState.INPUT, true));  // Scale factor for width
        addAttribute(new Attribute(this, Double.class, "heightScale", IOState.INPUT, true)); // Scale factor for height

        // Output
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
            Double widthScale = getAttributeValueAs("widthScale", Double.class);
            Double heightScale = getAttributeValueAs("heightScale", Double.class);

            if (inputImage == null || widthScale == null || heightScale == null) {
                setError("Input image and both scale factors are required");
                return;
            }

            if (widthScale <= 0 || heightScale <= 0) {
                setError("Scale factors must be greater than 0");
                return;
            }

            int originalWidth = inputImage.getWidth();
            int originalHeight = inputImage.getHeight();

            // Calculate new dimensions
            int targetWidth = (int) Math.round(originalWidth * widthScale);
            int targetHeight = (int) Math.round(originalHeight * heightScale);

            // Scale the image
            BufferedImage outputImage = scaleImage(inputImage, targetWidth, targetHeight);
            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error scaling image: " + e.getMessage());
        }
    }

    private BufferedImage scaleImage(BufferedImage inputImage, int targetWidth, int targetHeight) {
        BufferedImage outputImage = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = outputImage.createGraphics();

        // Set high-quality rendering hints
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Draw the scaled image
        g2d.drawImage(inputImage, 0, 0, targetWidth, targetHeight, null);
        g2d.dispose();

        return outputImage;
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}
