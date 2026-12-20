package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Color;
import java.awt.image.BufferedImage;

public class ImageReplaceColorNode extends Node {
    {
        nodeDescription = "Replaces pixels within per-channel tolerance of sourceColor with targetColor, optionally overriding alpha with targetAlpha, and returns the replacement count.";
    }


    public ImageReplaceColorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        // Colors can be provided as hex strings ("#RRGGBB", "0xRRGGBB", "RRGGBB"),
        // java.awt.Color, or packed RGB ints (0xRRGGBB). Alpha is preserved by default.
        addAttribute(new Attribute(this, Object.class, "sourceColor", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "targetColor", IOState.INPUT, true));
        // Optional tolerance (0-255). 0 = exact match only. Default 0.
        addAttribute(new Attribute(this, Integer.class, "tolerance", IOState.INPUT, false, 0));
        // If true, replace alpha with targetAlpha; else preserve each pixel's original alpha
        addAttribute(new Attribute(this, Boolean.class, "overrideAlpha", IOState.INPUT, false, false));
        // Optional target alpha (0-255) used only when overrideAlpha is true
        addAttribute(new Attribute(this, Integer.class, "targetAlpha", IOState.INPUT, false, 255));

        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "pixelsReplaced", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Object sourceColorObj = getAttribute("sourceColor").getValue();
        Object targetColorObj = getAttribute("targetColor").getValue();
        Integer sourceColor = parseColorToRgb(sourceColorObj);
        Integer targetColor = parseColorToRgb(targetColorObj);
        Integer tolerance = getAttributeValueAs("tolerance", Integer.class);
        Boolean overrideAlpha = getAttributeValueAs("overrideAlpha", Boolean.class);
        Integer targetAlpha = getAttributeValueAs("targetAlpha", Integer.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }
        if (sourceColor == null) {
            setError("sourceColor is required (Color, #RRGGBB, or 0xRRGGBB) ");
            return;
        }
        if (targetColor == null) {
            setError("targetColor is required (Color, #RRGGBB, or 0xRRGGBB) ");
            return;
        }

        if (tolerance == null) tolerance = 0;
        if (overrideAlpha == null) overrideAlpha = false;
        if (targetAlpha == null) targetAlpha = 255;
        tolerance = clamp(0, tolerance, 255);
        targetAlpha = clamp(0, targetAlpha, 255);

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            int pixelsReplaced = 0;

            int sr = (sourceColor >>> 16) & 0xFF;
            int sg = (sourceColor >>> 8) & 0xFF;
            int sb = sourceColor & 0xFF;

            int tr = (targetColor >>> 16) & 0xFF;
            int tg = (targetColor >>> 8) & 0xFF;
            int tb = targetColor & 0xFF;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;

                    if (withinTolerance(r, g, b, sr, sg, sb, tolerance)) {
                        int newA = overrideAlpha ? targetAlpha : a;
                        int newArgb = (newA << 24) | (tr << 16) | (tg << 8) | tb;
                        outputImage.setRGB(x, y, newArgb);
                        pixelsReplaced++;
                    } else {
                        outputImage.setRGB(x, y, argb);
                    }
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("pixelsReplaced", pixelsReplaced);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error replacing color: " + e.getMessage());
        }
    }

    private boolean withinTolerance(int r, int g, int b, int sr, int sg, int sb, int tol) {
        if (tol <= 0) {
            return r == sr && g == sg && b == sb;
        }
        int dr = Math.abs(r - sr);
        int dg = Math.abs(g - sg);
        int db = Math.abs(b - sb);
        return dr <= tol && dg <= tol && db <= tol;
    }

    private int clamp(int lo, int v, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("pixelsReplaced", 0);
        setAttributeValue("error", message);
    }

    private Integer parseColorToRgb(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof Integer) {
                int v = (Integer) value;
                // If an ARGB was passed, drop alpha to get 0xRRGGBB
                if ((v & 0xFF000000) != 0 && (v >>> 24) != 0) {
                    return v & 0x00FFFFFF;
                }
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
                    // Possibly AARRGGBB; drop alpha
                    int argb = (int) Long.parseLong(s, 16);
                    return argb & 0x00FFFFFF;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }
}


