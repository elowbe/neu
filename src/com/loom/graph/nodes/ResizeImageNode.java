package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Image;
import java.awt.image.BufferedImage;

public class ResizeImageNode extends Node {
    {
        nodeDescription = "Smoothly resizes an image to exact width and height, allowing aspect-ratio distortion, and returns an ARGB image.";
    }

    public ResizeImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Integer width = getAttributeValueAs("width", Integer.class);
        Integer height = getAttributeValueAs("height", Integer.class);

        if (inputImage == null || width == null || height == null) {
            setError("Input image, width, or height is null");
            return;
        }

        if (width <= 0 || height <= 0) {
            setError("Width and height must be positive");
            return;
        }

        try {
            Image resizedImage = inputImage.getScaledInstance(width, height, Image.SCALE_SMOOTH);
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            outputImage.getGraphics().drawImage(resizedImage, 0, 0, null);

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error resizing image: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}