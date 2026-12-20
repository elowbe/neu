package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

public class ImageResizeAndFitNode extends Node {
    {
        nodeDescription = "Scales an image proportionally to fit targetWidth/targetHeight and centers it over the chosen background, returning the letterbox/pillarbox mode and padding-area percentage.";
    }

    public ImageResizeAndFitNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "backgroundColor", IOState.INPUT, false));
        
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "resizeMode", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Double.class, "blackBarPercentage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Integer targetWidth = getAttributeValueAs("targetWidth", Number.class).intValue();
        Integer targetHeight = getAttributeValueAs("targetHeight", Number.class).intValue();
        Color backgroundColor = (Color) getAttribute("backgroundColor").getValue();
        
        // Default background color to black if not specified
        if (backgroundColor == null) {
            backgroundColor = Color.BLACK;
        }

        if (inputImage == null || targetWidth == null || targetHeight == null) {
            setError("Missing required input parameters");
            return;
        }

        if (targetWidth <= 0 || targetHeight <= 0) {
            setError("Target width and height must be positive");
            return;
        }

        try {
            int originalWidth = inputImage.getWidth();
            int originalHeight = inputImage.getHeight();
            
            // Calculate aspect ratios
            double originalAspectRatio = (double) originalWidth / originalHeight;
            double targetAspectRatio = (double) targetWidth / targetHeight;
            
            // Calculate scaling factors and determine which approach has less black bars
            int scaledWidth, scaledHeight;
            String resizeMode;
            double blackBarPercentage;
            
            if (originalAspectRatio > targetAspectRatio) {
                // Original is wider, scale to fit width (black bars on top/bottom)
                scaledWidth = targetWidth;
                scaledHeight = (int) Math.round(targetWidth / originalAspectRatio);
                resizeMode = "letterbox"; // black bars on top/bottom
            } else {
                // Original is taller, scale to fit height (black bars on left/right)
                scaledWidth = (int) Math.round(targetHeight * originalAspectRatio);
                scaledHeight = targetHeight;
                resizeMode = "pillarbox"; // black bars on left/right
            }
            
            // Calculate black bar percentage
            double totalArea = targetWidth * targetHeight;
            double imageArea = scaledWidth * scaledHeight;
            blackBarPercentage = ((totalArea - imageArea) / totalArea) * 100.0;
            
            // Create the output image with target dimensions
            BufferedImage outputImage = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = outputImage.createGraphics();
            
            // Set high quality rendering
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            // Fill background with specified color
            g2d.setColor(backgroundColor);
            g2d.fillRect(0, 0, targetWidth, targetHeight);
            
            // Scale the input image
            Image scaledImage = inputImage.getScaledInstance(scaledWidth, scaledHeight, Image.SCALE_SMOOTH);
            
            // Calculate position to center the scaled image
            int x = (targetWidth - scaledWidth) / 2;
            int y = (targetHeight - scaledHeight) / 2;
            
            // Draw the scaled image centered on the background
            g2d.drawImage(scaledImage, x, y, null);
            g2d.dispose();
            
            // Set outputs
            getAttribute("outputImage").setValue(outputImage);
            getAttribute("resizeMode").setValue(resizeMode);
            getAttribute("blackBarPercentage").setValue(blackBarPercentage);
            getAttribute("error").setValue(null);
            
        } catch (Exception e) {
            setError("Error resizing and fitting image: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("resizeMode").setValue(null);
        getAttribute("blackBarPercentage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 