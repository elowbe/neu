package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageInvertColorsNode extends Node {
    {
        nodeDescription = "Replaces each RGB channel with 255 minus its value while preserving the image's alpha channel.";
    }

    public ImageInvertColorsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int rgba = inputImage.getRGB(x, y);

                    int a = (rgba >>> 24) & 0xFF;
                    int r = (rgba >>> 16) & 0xFF;
                    int g = (rgba >>> 8) & 0xFF;
                    int b = rgba & 0xFF;

                    int ir = 255 - r;
                    int ig = 255 - g;
                    int ib = 255 - b;

                    int inverted = (a << 24) | (ir << 16) | (ig << 8) | ib;
                    outputImage.setRGB(x, y, inverted);
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error inverting image colors: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}


