package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class BrightnessAdjustmentNode extends Node {
    {
        nodeDescription = "Multiplies each pixel's HSB brightness by brightnessAdjustment, clamps brightness to zero through one, and preserves the original alpha.";
    }

    public BrightnessAdjustmentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "brightnessAdjustment", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        double brightnessAdjustment = Double.valueOf(getAttribute("brightnessAdjustment").getValue().toString());

        if (inputImage == null) {
            setError("Input image or brightness adjustment parameter is null");
            return;
        }

        try {
            BufferedImage outputImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(), BufferedImage.TYPE_INT_ARGB);

            for (int x = 0; x < inputImage.getWidth(); x++) {
                for (int y = 0; y < inputImage.getHeight(); y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color color = new Color(rgb, true);
                    float[] hsb = Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null);

                    // Adjust brightness
                    hsb[2] = (float)Math.max(0f, Math.min(1f, hsb[2] * brightnessAdjustment));

                    int adjustedRGB = Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]);
                    outputImage.setRGB(x, y, (adjustedRGB & 0x00FFFFFF) | (color.getAlpha() << 24));
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error adjusting brightness: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}