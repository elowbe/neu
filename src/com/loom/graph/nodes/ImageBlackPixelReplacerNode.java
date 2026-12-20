package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageBlackPixelReplacerNode extends Node {
    {
        nodeDescription = "Replaces pixels at or below blackThreshold with pixels from a background image scaled to the main image's dimensions; returns the combined image and replacement count.";
    }

    public ImageBlackPixelReplacerNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "mainImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "backgroundImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "highQuality", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, Integer.class, "blackThreshold", IOState.INPUT, false, 0));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "pixelsReplaced", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage mainImage = getAttributeValueAs("mainImage", BufferedImage.class);
        BufferedImage backgroundImage = getAttributeValueAs("backgroundImage", BufferedImage.class);
        Boolean highQuality = getAttributeValueAs("highQuality", Boolean.class);
        Integer blackThreshold = getAttributeValueAs("blackThreshold", Integer.class);

        if (mainImage == null || backgroundImage == null) {
            setError("Both main image and background image are required");
            return;
        }

        if (highQuality == null) highQuality = true;
        if (blackThreshold == null) blackThreshold = 0;

        try {
            BufferedImage result = replaceBlackPixels(mainImage, backgroundImage, highQuality, blackThreshold);
            setAttributeValue("outputImage", result);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error replacing black pixels: " + e.getMessage());
        }
    }

    private BufferedImage replaceBlackPixels(BufferedImage mainImage, BufferedImage backgroundImage, 
                                           boolean highQuality, int blackThreshold) {
        int width = mainImage.getWidth();
        int height = mainImage.getHeight();
        
        // Create stretched background image to match main image dimensions
        BufferedImage stretchedBackground = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = stretchedBackground.createGraphics();
        
        if (highQuality) {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        } else {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        }
        
        // Stretch background image to fill the entire canvas
        g2d.drawImage(backgroundImage, 0, 0, width, height, null);
        g2d.dispose();
        
        // Create output image
        BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int pixelsReplaced = 0;
        
        // Process each pixel
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int mainPixel = mainImage.getRGB(x, y);
                
                // Check if pixel is black (or within threshold of black)
                if (isBlackPixel(mainPixel, blackThreshold)) {
                    // Replace with background pixel
                    int backgroundPixel = stretchedBackground.getRGB(x, y);
                    outputImage.setRGB(x, y, backgroundPixel);
                    pixelsReplaced++;
                } else {
                    // Keep original pixel
                    outputImage.setRGB(x, y, mainPixel);
                }
            }
        }
        
        setAttributeValue("pixelsReplaced", pixelsReplaced);
        return outputImage;
    }
    
    private boolean isBlackPixel(int rgb, int threshold) {
        // Extract RGB components
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        
        // Check if all components are within threshold of black
        return red <= threshold && green <= threshold && blue <= threshold;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("pixelsReplaced", 0);
        setAttributeValue("error", message);
    }
} 