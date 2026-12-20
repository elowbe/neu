package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.awt.Image;
import java.awt.image.BufferedImage;

public class ResizeImageKeepAspectRatioNode extends Node {
    {
        nodeDescription = "Smoothly scales an image proportionally to fit maxWidth/maxHeight, allowing enlargement, and returns the resized ARGB image without padding.";
    }

    public ResizeImageKeepAspectRatioNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "maxWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "maxHeight", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Integer maxWidth = getAttributeValueAs("maxWidth", Integer.class);
        Integer maxHeight = getAttributeValueAs("maxHeight", Integer.class);

        if (inputImage == null || maxWidth == null || maxHeight == null) {
            getAttribute("outputImage").setValue(null);
            getAttribute("error").setValue("Missing input parameters");
            return;
        }

        try {
            int originalWidth = inputImage.getWidth();
            int originalHeight = inputImage.getHeight();

            // Calculate scaling factors
            double widthScale = (double) maxWidth / originalWidth;
            double heightScale = (double) maxHeight / originalHeight;
            double scale = Math.min(widthScale, heightScale);

            // Calculate new dimensions
            int newWidth = (int) (originalWidth * scale);
            int newHeight = (int) (originalHeight * scale);

            // Create resized image
            Image scaledImage = inputImage.getScaledInstance(newWidth, newHeight, Image.SCALE_SMOOTH);
            BufferedImage outputImage = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_ARGB);
            outputImage.getGraphics().drawImage(scaledImage, 0, 0, null);

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("outputImage").setValue(null);
            getAttribute("error").setValue("Error resizing image: " + e.getMessage());
        }
    }
}