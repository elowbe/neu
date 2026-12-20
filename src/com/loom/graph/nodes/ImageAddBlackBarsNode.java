package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageAddBlackBarsNode extends Node {
    {
        nodeDescription = "Adds barHeight opaque black rows above and below an image, increasing its height by twice barHeight while preserving the image's original size.";
    }

    public ImageAddBlackBarsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "barHeight", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer barHeight = getAttributeValueAs("barHeight", Integer.class);

        if (inputImage == null || barHeight == null) {
            setError("Input image and bar height are required");
            return;
        }
        if (barHeight < 0) {
            setError("Bar height must be non-negative");
            return;
        }

        try {
            int newHeight = inputImage.getHeight() + 2 * barHeight;
            int width = inputImage.getWidth();

            BufferedImage outputImage = new BufferedImage(width, newHeight, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = outputImage.createGraphics();

            // Fill top bar
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, 0, width, barHeight);

            // Draw original image
            g2d.drawImage(inputImage, 0, barHeight, null);

            // Fill bottom bar
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, barHeight + inputImage.getHeight(), width, barHeight);

            g2d.dispose();

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error adding black bars: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
} 