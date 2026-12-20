package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VerticalCenterStripNode extends Node {
    {
        nodeDescription = "Draws a colored centered vertical strip over an image; width at most one is a fraction of the image width and larger values are pixel widths.";
    }


    public VerticalCenterStripNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Color color = getAttributeValueAs("color", Color.class);
        Double widthValue = getAttributeValueAs("width", Double.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }
        if (color == null) {
            setError("Color is required");
            return;
        }
        if (widthValue == null) {
            setError("Width is required");
            return;
        }

        try {
            int imgWidth = inputImage.getWidth();
            int imgHeight = inputImage.getHeight();

            int stripWidth;
            if (widthValue <= 0) {
                setError("Width must be positive");
                return;
            }
            if (widthValue <= 1.0) {
                stripWidth = (int) Math.round(widthValue * imgWidth);
            } else {
                stripWidth = (int) Math.round(widthValue);
            }
            if (stripWidth < 1) {
                stripWidth = 1;
            }
            if (stripWidth > imgWidth) {
                stripWidth = imgWidth;
            }

            int x = (imgWidth - stripWidth) / 2;

            BufferedImage outputImage = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = outputImage.createGraphics();
            g2d.drawImage(inputImage, 0, 0, null);
            g2d.setColor(color);
            g2d.fillRect(x, 0, stripWidth, imgHeight);
            g2d.dispose();

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error drawing vertical strip: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}


