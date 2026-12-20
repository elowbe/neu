package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Image;
import java.awt.image.BufferedImage;

/**
 * Node that scales an image to a target megapixel amount while preserving aspect ratio.
 * One megapixel equals 1,000,000 pixels (width * height).
 * The default target is 1 megapixel.
 */
public class ScaleImageToMegapixelsNode extends Node {
    {
        nodeDescription = "Resizes an image proportionally to approximately the requested total megapixel count and returns the resized image with status.";
    }

    public ScaleImageToMegapixelsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "megapixels", IOState.INPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        
        // Get megapixels (default to 1.0)
        Double megapixels = 1.0;
        Object megapixelsValue = getAttribute("megapixels").getValue();
        if (megapixelsValue != null) {
            if (megapixelsValue instanceof Double) {
                megapixels = (Double) megapixelsValue;
            } else if (megapixelsValue instanceof Number) {
                megapixels = ((Number) megapixelsValue).doubleValue();
            } else {
                try {
                    megapixels = Double.parseDouble(megapixelsValue.toString());
                } catch (NumberFormatException e) {
                    getAttribute("outputImage").setValue(null);
                    getAttribute("error").setValue("Invalid megapixels value: " + megapixelsValue);
                    getAttribute("status").setValue("Error: Invalid megapixels value");
                    return;
                }
            }
        }

        if (inputImage == null) {
            getAttribute("outputImage").setValue(null);
            getAttribute("error").setValue("Input image is null");
            getAttribute("status").setValue("Error: Input image is null");
            return;
        }

        if (megapixels <= 0) {
            getAttribute("outputImage").setValue(null);
            getAttribute("error").setValue("Megapixels must be positive");
            getAttribute("status").setValue("Error: Megapixels must be positive");
            return;
        }

        try {
            int originalWidth = inputImage.getWidth();
            int originalHeight = inputImage.getHeight();
            
            if (originalWidth <= 0 || originalHeight <= 0) {
                getAttribute("outputImage").setValue(null);
                getAttribute("error").setValue("Invalid image dimensions");
                getAttribute("status").setValue("Error: Invalid image dimensions");
                return;
            }

            // Calculate aspect ratio
            double aspectRatio = (double) originalWidth / (double) originalHeight;
            
            // Calculate target pixel count
            double targetPixels = megapixels * 1_000_000.0;
            
            // Calculate new dimensions while preserving aspect ratio
            // width * height = targetPixels
            // width / height = aspectRatio
            // Therefore: height = sqrt(targetPixels / aspectRatio)
            //            width = height * aspectRatio
            double newHeight = Math.sqrt(targetPixels / aspectRatio);
            double newWidth = newHeight * aspectRatio;
            
            // Round to integers
            int outputWidth = (int) Math.round(newWidth);
            int outputHeight = (int) Math.round(newHeight);
            
            // Ensure we have at least 1 pixel in each dimension
            if (outputWidth < 1) outputWidth = 1;
            if (outputHeight < 1) outputHeight = 1;
            
            // Create resized image
            Image scaledImage = inputImage.getScaledInstance(outputWidth, outputHeight, Image.SCALE_SMOOTH);
            BufferedImage outputImage = new BufferedImage(outputWidth, outputHeight, BufferedImage.TYPE_INT_ARGB);
            outputImage.getGraphics().drawImage(scaledImage, 0, 0, null);

            // Calculate actual pixel count for status
            long actualPixels = (long) outputWidth * (long) outputHeight;
            double actualMegapixels = actualPixels / 1_000_000.0;
            
            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
            getAttribute("status").setValue(String.format(
                "Scaled image from %dx%d to %dx%d (%.3f megapixels)",
                originalWidth, originalHeight, outputWidth, outputHeight, actualMegapixels
            ));
        } catch (Exception e) {
            getAttribute("outputImage").setValue(null);
            getAttribute("error").setValue("Error scaling image: " + e.getMessage());
            getAttribute("status").setValue("Error: " + e.getMessage());
        }
    }
}

