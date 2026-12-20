package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

public class CropImageNode extends Node {
    {
        nodeDescription = "Copies the rectangular image region at zero-based x,y with the supplied width and height into a new image; rejects rectangles outside image bounds.";
    }

    public CropImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer x = getAttributeValueAs("x", Integer.class);
        Integer y = getAttributeValueAs("y", Integer.class);
        Integer width = getAttributeValueAs("width", Integer.class);
        Integer height = getAttributeValueAs("height", Integer.class);

        if (inputImage == null || x == null || y == null || width == null || height == null) {
            setError("Input image or crop parameters are null");
            return;
        }

        if (x < 0 || y < 0 || width <= 0 || height <= 0) {
            setError("Invalid crop parameters. x and y must be non-negative, width and height must be positive");
            return;
        }

        if (x + width > inputImage.getWidth() || y + height > inputImage.getHeight()) {
            setError(String.format(
                "Invalid crop area. Image size: %dx%d. Requested crop: x=%d, y=%d, width=%d, height=%d (ends at %d,%d). Crop exceeds image bounds (%d,%d).",
                inputImage.getWidth(),
                inputImage.getHeight(),
                x,
                y,
                width,
                height,
                x + width,
                y + height,
                inputImage.getWidth(),
                inputImage.getHeight()
            ));
            return;
        }

        try {
            BufferedImage croppedImage = inputImage.getSubimage(x, y, width, height);
            
            // Create a copy of the cropped image to ensure it's writable
            BufferedImage copyOfCropped = new BufferedImage(croppedImage.getWidth(), croppedImage.getHeight(), BufferedImage.TYPE_INT_ARGB);
            copyOfCropped.getGraphics().drawImage(croppedImage, 0, 0, null);

            getAttribute("outputImage").setValue(copyOfCropped);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error cropping image: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}