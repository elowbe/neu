package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageEquirectangularWarpNode extends Node {
    {
        nodeDescription = "Pads an image to a centered 2:1 canvas and applies an equirectangular projection warp using the requested field of view and sampling-quality option.";
    }

    public ImageEquirectangularWarpNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "fovDegrees", IOState.INPUT, false, 90.0));
        addAttribute(new Attribute(this, Boolean.class, "highQuality", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Double fovDegrees = getAttributeValueAs("fovDegrees", Double.class);
        Boolean highQuality = getAttributeValueAs("highQuality", Boolean.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        if (fovDegrees == null) fovDegrees = 90.0;
        if (highQuality == null) highQuality = true;

        try {
            // First, convert input to 2:1 aspect ratio using black bars
            BufferedImage paddedImage = convertTo2x1AspectRatio(inputImage);
            
            // Then apply equirectangular warp
            BufferedImage warpedImage = applyEquirectangularWarp(paddedImage, fovDegrees, highQuality);
            setAttributeValue("outputImage", warpedImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error applying equirectangular warp: " + e.getMessage());
        }
    }

    private BufferedImage convertTo2x1AspectRatio(BufferedImage inputImage) {
        int originalWidth = inputImage.getWidth();
        int originalHeight = inputImage.getHeight();
        double currentAspectRatio = (double) originalWidth / originalHeight;
        
        // Target is 2:1 aspect ratio
        double targetAspectRatio = 2.0;
        
        if (Math.abs(currentAspectRatio - targetAspectRatio) < 0.01) {
            // Already 2:1, no padding needed
            return inputImage;
        }
        
        // Calculate the final canvas size and scaled image size
        int canvasWidth, canvasHeight;
        int scaledWidth, scaledHeight;
        int leftPadding, topPadding;
        
        // Determine canvas size based on which dimension should be maximized
        if (currentAspectRatio < targetAspectRatio) {
            // Image is taller/narrower than 2:1, scale to fit height and add horizontal padding
            canvasHeight = originalHeight;
            canvasWidth = (int) Math.round(originalHeight * targetAspectRatio);
            
            // Scale image to fit within canvas while preserving aspect ratio
            scaledHeight = canvasHeight;
            scaledWidth = (int) Math.round(scaledHeight * currentAspectRatio);
            
            leftPadding = (canvasWidth - scaledWidth) / 2;
            topPadding = 0;
        } else {
            // Image is wider than 2:1, scale to fit width and add vertical padding
            canvasWidth = originalWidth;
            canvasHeight = (int) Math.round(originalWidth / targetAspectRatio);
            
            // Scale image to fit within canvas while preserving aspect ratio
            scaledWidth = canvasWidth;
            scaledHeight = (int) Math.round(scaledWidth / currentAspectRatio);
            
            leftPadding = 0;
            topPadding = (canvasHeight - scaledHeight) / 2;
        }
        
        // Create new image with black background
        BufferedImage paddedImage = new BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = paddedImage.createGraphics();
        
        // Enable high quality scaling
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        
        // Fill with black
        g2d.setColor(Color.BLACK);
        g2d.fillRect(0, 0, canvasWidth, canvasHeight);
        
        // Draw scaled image centered, preserving aspect ratio
        g2d.drawImage(inputImage, leftPadding, topPadding, scaledWidth, scaledHeight, null);
        g2d.dispose();
        
        return paddedImage;
    }

    private BufferedImage applyEquirectangularWarp(BufferedImage inputImage, double fovDegrees, boolean highQuality) {
        int width = inputImage.getWidth();
        int height = inputImage.getHeight();
        
        BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = outputImage.createGraphics();
        
        if (highQuality) {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        }
        
        // Fill with black background
        g2d.setColor(Color.BLACK);
        g2d.fillRect(0, 0, width, height);
        
        double fovRadians = Math.toRadians(fovDegrees);
        double halfWidth = width / 2.0;
        double halfHeight = height / 2.0;
        
        // Process each pixel in the output image
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // Convert output coordinates to normalized coordinates (-1 to 1)
                double nx = (x - halfWidth) / halfWidth;
                double ny = (y - halfHeight) / halfHeight;
                
                // Convert to spherical coordinates
                double longitude = nx * Math.PI; // -π to π
                double latitude = ny * Math.PI / 2; // -π/2 to π/2
                
                // Apply equirectangular projection (inverse)
                // Convert spherical coordinates to 3D point on unit sphere
                double cosLat = Math.cos(latitude);
                double px = cosLat * Math.sin(longitude);
                double py = Math.sin(latitude);
                double pz = cosLat * Math.cos(longitude);
                
                // Project 3D point to 2D plane using perspective projection
                // This simulates looking at the sphere from inside
                if (pz > 0) { // Only process points facing towards us
                    double scale = Math.tan(fovRadians / 2);
                    double projX = px / pz * scale;
                    double projY = py / pz * scale;
                    
                    // Clamp to prevent extreme distortion
                    if (Math.abs(projX) <= 1.0 && Math.abs(projY) <= 1.0) {
                        // Convert back to source image coordinates
                        int srcX = (int) Math.round((projX + 1) * halfWidth);
                        int srcY = (int) Math.round((projY + 1) * halfHeight);
                        
                        // Ensure coordinates are within bounds
                        if (srcX >= 0 && srcX < width && srcY >= 0 && srcY < height) {
                            int rgb = inputImage.getRGB(srcX, srcY);
                            outputImage.setRGB(x, y, rgb);
                        }
                    }
                }
            }
        }
        
        g2d.dispose();
        return outputImage;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
} 