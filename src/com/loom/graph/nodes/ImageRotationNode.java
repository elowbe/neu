package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

public class ImageRotationNode extends Node {
    {
        nodeDescription = "Rotates an image by the supplied angle in degrees and expands the transparent canvas to contain the rotated image.";
    }

    public ImageRotationNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "degrees", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Number degreesValue = (Number) getAttribute("degrees").getValue();

        if (inputImage == null || degreesValue == null) {
            setError("Input image or degrees is null");
            return;
        }

        double degrees = degreesValue.doubleValue();

        try {
            BufferedImage rotatedImage = rotateImage(inputImage, degrees);
            getAttribute("outputImage").setValue(rotatedImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error rotating image: " + e.getMessage());
        }
    }

    private BufferedImage rotateImage(BufferedImage image, double degrees) {
        double radians = Math.toRadians(degrees);

        // Calculate the bounding box for the rotated image
        double sin = Math.abs(Math.sin(radians));
        double cos = Math.abs(Math.cos(radians));

        int width = image.getWidth();
        int height = image.getHeight();

        int newWidth = (int) Math.round(width * cos + height * sin);
        int newHeight = (int) Math.round(width * sin + height * cos);

        // Create the rotated image
        BufferedImage rotatedImage = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = rotatedImage.createGraphics();

        // Set rendering hints for better quality
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Move to center of new image and rotate
        g2d.translate(newWidth / 2.0, newHeight / 2.0);
        g2d.rotate(radians);

        // Draw the original image centered at the origin (which is now the center due to translate)
        g2d.translate(-width / 2.0, -height / 2.0);
        g2d.drawImage(image, 0, 0, null);

        g2d.dispose();

        return rotatedImage;
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}
