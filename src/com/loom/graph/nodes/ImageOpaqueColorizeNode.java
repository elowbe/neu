package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Color;
import java.awt.image.BufferedImage;

public class ImageOpaqueColorizeNode extends Node {
    {
        nodeDescription = "Recolors every pixel with nonzero alpha to targetColor, optionally forcing its alpha to fully opaque; leaves fully transparent pixels unchanged and reports the recolored count.";
    }


    public ImageOpaqueColorizeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        // Accept Color, hex string ("#RRGGBB", "0xRRGGBB", "RRGGBB"), or int 0xRRGGBB
        addAttribute(new Attribute(this, Object.class, "targetColor", IOState.INPUT, true));
        // If true, force alpha to 255 for recolored pixels; otherwise preserve original alpha (which is 255 for opaque)
        addAttribute(new Attribute(this, Boolean.class, "forceAlpha", IOState.INPUT, false, true));

        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "pixelsRecolored", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Object targetColorObj = getAttribute("targetColor").getValue();
        Boolean forceAlpha = getAttributeValueAs("forceAlpha", Boolean.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        Integer targetRgb = parseColorToRgb(targetColorObj);
        if (targetRgb == null) {
            setError("targetColor is required (Color, #RRGGBB, or 0xRRGGBB)");
            return;
        }
        if (forceAlpha == null) forceAlpha = true;

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            int pixelsRecolored = 0;

            int tr = (targetRgb >>> 16) & 0xFF;
            int tg = (targetRgb >>> 8) & 0xFF;
            int tb = targetRgb & 0xFF;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    if (a > 0) {
                        int newA = forceAlpha ? 255 : a;
                        int newArgb = (newA << 24) | (tr << 16) | (tg << 8) | tb;
                        outputImage.setRGB(x, y, newArgb);
                        pixelsRecolored++;
                    } else {
                        outputImage.setRGB(x, y, argb);
                    }
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("pixelsRecolored", pixelsRecolored);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error recoloring opaque pixels: " + e.getMessage());
        }
    }

    private Integer parseColorToRgb(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof Integer) {
                int v = (Integer) value;
                return v & 0x00FFFFFF;
            }
            if (value instanceof Color) {
                Color c = (Color) value;
                return (c.getRed() << 16) | (c.getGreen() << 8) | c.getBlue();
            }
            if (value instanceof String) {
                String s = ((String) value).trim();
                if (s.isEmpty()) return null;
                if (s.startsWith("#")) s = s.substring(1);
                if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
                if (s.length() == 6) {
                    int rgb = Integer.parseInt(s, 16);
                    return rgb & 0x00FFFFFF;
                }
                if (s.length() == 8) {
                    int argb = (int) Long.parseLong(s, 16);
                    return argb & 0x00FFFFFF;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("pixelsRecolored", 0);
        setAttributeValue("error", message);
    }
}


