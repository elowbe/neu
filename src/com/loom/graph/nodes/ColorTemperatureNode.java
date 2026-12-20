package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class ColorTemperatureNode extends Node {
    {
        nodeDescription = "Warms an image for positive temperatureAdjustment by increasing red and reducing blue, or cools it for negative values; preserves green and alpha.";
    }

    public ColorTemperatureNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "temperatureAdjustment", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Double temperatureAdjustment = Double.valueOf(getAttribute("temperatureAdjustment").getValue().toString());
        if (inputImage == null || temperatureAdjustment == null) {
            setError("Input image or temperature adjustment parameter is null");
            return;
        }

        try {
            BufferedImage outputImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(), BufferedImage.TYPE_INT_ARGB);

            for (int x = 0; x < inputImage.getWidth(); x++) {
                for (int y = 0; y < inputImage.getHeight(); y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color color = new Color(rgb, true);

                    int r = color.getRed();
                    int g = color.getGreen();
                    int b = color.getBlue();

                    if (temperatureAdjustment > 0) {
                        // Warm up the image
                        r = Math.min(255, (int)(r * (1 + 0.02 * temperatureAdjustment)));
                        b = Math.max(0, (int)(b * (1 - 0.01 * temperatureAdjustment)));
                    } else {
                        // Cool down the image
                        r = Math.max(0, (int)(r * (1 + 0.01 * temperatureAdjustment)));
                        b = Math.min(255, (int)(b * (1 - 0.02 * temperatureAdjustment)));
                    }

                    Color adjustedColor = new Color(r, g, b, color.getAlpha());
                    outputImage.setRGB(x, y, adjustedColor.getRGB());
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error adjusting color temperature: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}