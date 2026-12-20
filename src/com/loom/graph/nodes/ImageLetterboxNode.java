package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageLetterboxNode extends Node {
    {
        nodeDescription = "Centers an image on an opaque 4:3 canvas of the original height, padding narrow images with black or cropping wide images horizontally; does not scale the source.";
    }

    private static final double TARGET_ASPECT_RATIO = 4.0 / 3.0;
    
    public ImageLetterboxNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        try {
            double currentAspectRatio = (double) inputImage.getWidth() / inputImage.getHeight();
            
            // Only process if image is portrait (aspect ratio < 1) and not already 4:3
            if ( Math.abs(currentAspectRatio - TARGET_ASPECT_RATIO) > 0.01) {
                // Calculate new width needed for 4:3 aspect ratio while keeping height the same
                int targetWidth = (int) Math.round(inputImage.getHeight() * TARGET_ASPECT_RATIO);
                
                // Create new black canvas with target dimensions
                BufferedImage letterboxed = new BufferedImage(
                    targetWidth,
                    inputImage.getHeight(),
                    BufferedImage.TYPE_INT_RGB
                );
                
                // Calculate offset to center the original image
                int xOffset = (targetWidth - inputImage.getWidth()) / 2;
                
                // Draw original image centered in the new frame
                letterboxed.createGraphics().drawImage(inputImage, xOffset, 0, null);
                
                getAttribute("outputImage").setValue(letterboxed);
                getAttribute("error").setValue(null);
            } else {
                // If image is landscape or already 4:3, pass through unchanged
                getAttribute("outputImage").setValue(inputImage);
                getAttribute("error").setValue(null);
            }
        } catch (Exception e) {
            setError("Error adding letterbox: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}