package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageAspectRatioMatcherNode extends Node {
    {
        nodeDescription = "Pads an image with black bars to achieve targetAspectRatio without scaling its original pixels. Supports choosing bar placement and returns individual top/bottom/left/right padding sizes.";
    }

    public ImageAspectRatioMatcherNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "targetAspectRatio", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "barPosition", IOState.INPUT, false, "auto"));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "topBarHeight", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "bottomBarHeight", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "leftBarWidth", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "rightBarWidth", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Double targetAspectRatio = getAttributeValueAs("targetAspectRatio", Double.class);
        String barPosition = getAttributeValueAs("barPosition", String.class);

        if (inputImage == null || targetAspectRatio == null) {
            setError("Input image and target aspect ratio are required");
            return;
        }
        if (targetAspectRatio <= 0) {
            setError("Target aspect ratio must be positive");
            return;
        }

        try {
            int originalWidth = inputImage.getWidth();
            int originalHeight = inputImage.getHeight();
            double currentAspectRatio = (double) originalWidth / originalHeight;

            BufferedImage outputImage;
            int topBarHeight = 0;
            int bottomBarHeight = 0;
            int leftBarWidth = 0;
            int rightBarWidth = 0;

            if (Math.abs(currentAspectRatio - targetAspectRatio) < 0.01) {
                // Already matches target aspect ratio, no bars needed
                outputImage = inputImage;
            } else if (currentAspectRatio < targetAspectRatio) {
                // Image is too tall (narrow), need to add vertical bars (left/right) to make it wider
                // Calculate how much width we need to add to match the target ratio
                int requiredWidth = (int) Math.round(originalHeight * targetAspectRatio);
                int totalBarWidth = requiredWidth - originalWidth;
                
                if ("left".equalsIgnoreCase(barPosition)) {
                    leftBarWidth = totalBarWidth;
                    rightBarWidth = 0;
                } else if ("right".equalsIgnoreCase(barPosition)) {
                    leftBarWidth = 0;
                    rightBarWidth = totalBarWidth;
                } else {
                    // Auto or center - split bars evenly
                    leftBarWidth = totalBarWidth / 2;
                    rightBarWidth = totalBarWidth - leftBarWidth; // Handle odd numbers
                }
                
                outputImage = createImageWithVerticalBars(inputImage, leftBarWidth, rightBarWidth);
            } else {
                // Image is too wide (tall), need to add horizontal bars (top/bottom) to make it taller
                // Calculate how much height we need to add to match the target ratio
                int requiredHeight = (int) Math.round(originalWidth / targetAspectRatio);
                int totalBarHeight = requiredHeight - originalHeight;
                
                if ("top".equalsIgnoreCase(barPosition)) {
                    topBarHeight = totalBarHeight;
                    bottomBarHeight = 0;
                } else if ("bottom".equalsIgnoreCase(barPosition)) {
                    topBarHeight = 0;
                    bottomBarHeight = totalBarHeight;
                } else {
                    // Auto or center - split bars evenly
                    topBarHeight = totalBarHeight / 2;
                    bottomBarHeight = totalBarHeight - topBarHeight; // Handle odd numbers
                }
                
                outputImage = createImageWithHorizontalBars(inputImage, topBarHeight, bottomBarHeight);
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("topBarHeight", topBarHeight);
            setAttributeValue("bottomBarHeight", bottomBarHeight);
            setAttributeValue("leftBarWidth", leftBarWidth);
            setAttributeValue("rightBarWidth", rightBarWidth);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error adding black bars: " + e.getMessage());
        }
    }

    private BufferedImage createImageWithHorizontalBars(BufferedImage inputImage, int topBarHeight, int bottomBarHeight) {
        int newHeight = inputImage.getHeight() + topBarHeight + bottomBarHeight;
        int width = inputImage.getWidth();

        BufferedImage outputImage = new BufferedImage(width, newHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = outputImage.createGraphics();

        // Fill top bar
        if (topBarHeight > 0) {
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, 0, width, topBarHeight);
        }

        // Draw original image
        g2d.drawImage(inputImage, 0, topBarHeight, null);

        // Fill bottom bar
        if (bottomBarHeight > 0) {
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, topBarHeight + inputImage.getHeight(), width, bottomBarHeight);
        }

        g2d.dispose();
        return outputImage;
    }

    private BufferedImage createImageWithVerticalBars(BufferedImage inputImage, int leftBarWidth, int rightBarWidth) {
        int newWidth = inputImage.getWidth() + leftBarWidth + rightBarWidth;
        int height = inputImage.getHeight();

        BufferedImage outputImage = new BufferedImage(newWidth, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = outputImage.createGraphics();

        // Fill left bar
        if (leftBarWidth > 0) {
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, 0, leftBarWidth, height);
        }

        // Draw original image
        g2d.drawImage(inputImage, leftBarWidth, 0, null);

        // Fill right bar
        if (rightBarWidth > 0) {
            g2d.setColor(Color.BLACK);
            g2d.fillRect(leftBarWidth + inputImage.getWidth(), 0, rightBarWidth, height);
        }

        g2d.dispose();
        return outputImage;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("topBarHeight", 0);
        setAttributeValue("bottomBarHeight", 0);
        setAttributeValue("leftBarWidth", 0);
        setAttributeValue("rightBarWidth", 0);
        setAttributeValue("error", message);
    }
} 