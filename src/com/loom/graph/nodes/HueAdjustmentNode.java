package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;

public class HueAdjustmentNode extends Node {
    {
        nodeDescription = "Shifts each image pixel's hue by hueShift degrees, wraps the hue circle, and preserves saturation, brightness, and alpha.";
    }

    public HueAdjustmentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "hueShift", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Float hueShift = Float.valueOf(getAttribute("hueShift").getValue().toString());

        if (inputImage == null || hueShift == null) {
            setError("Input image or hue shift parameter is null");
            return;
        }

        try {
            BufferedImage outputImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(), BufferedImage.TYPE_INT_ARGB);

            for (int x = 0; x < inputImage.getWidth(); x++) {
                for (int y = 0; y < inputImage.getHeight(); y++) {
                    int rgb = inputImage.getRGB(x, y);
                    Color color = new Color(rgb, true);
                    float[] hsb = Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null);

                    // Adjust hue
                    hsb[0] = (hsb[0] + hueShift / 360f) % 1f;
                    if (hsb[0] < 0) hsb[0] += 1f;

                    int adjustedRGB = Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]);
                    outputImage.setRGB(x, y, (adjustedRGB & 0x00FFFFFF) | (color.getAlpha() << 24));
                }
            }

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error adjusting hue: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}