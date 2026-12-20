package com.loom.graph.nodes;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageDrawRectangleNode extends Node {
    {
        nodeDescription = "Draws a colored rectangle outline and optional top label on a copy of an image using the specified coordinates, dimensions, and stroke thickness.";
    }

    private static final Font LABEL_FONT = new Font("Arial", Font.BOLD, 14);
    private static final int LABEL_PADDING_X = 4;
    private static final int LABEL_PADDING_Y = 2;

    public ImageDrawRectangleNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "color", IOState.INPUT, false, Color.MAGENTA));
        addAttribute(new Attribute(this, Integer.class, "lineThickness", IOState.INPUT, false, 3));
        addAttribute(new Attribute(this, Boolean.class, "drawLabel", IOState.INPUT, false, false));
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false, ""));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer x = getAttributeValueAs("x", Integer.class);
        Integer y = getAttributeValueAs("y", Integer.class);
        Integer width = getAttributeValueAs("width", Integer.class);
        Integer height = getAttributeValueAs("height", Integer.class);
        Color color = getAttributeValueAs("color", Color.class);
        Integer lineThickness = getAttributeValueAs("lineThickness", Integer.class);
        Boolean drawLabel = getAttributeValueAs("drawLabel", Boolean.class);
        String label = getAttributeValueAs("label", String.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }
        if (x == null || y == null || width == null || height == null) {
            setError("x, y, width, and height are required");
            return;
        }
        if (width <= 0 || height <= 0) {
            setError("width and height must be positive integers");
            return;
        }

        if (color == null) {
            color = Color.MAGENTA;
        }
        if (lineThickness == null || lineThickness < 1) {
            lineThickness = 1;
        }
        if (drawLabel == null) {
            drawLabel = false;
        }
        if (label == null) {
            label = "";
        }

        try {
            BufferedImage outputImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = outputImage.createGraphics();
            try {
                g2d.drawImage(inputImage, 0, 0, null);
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2d.setColor(color);
                g2d.setStroke(new BasicStroke(lineThickness));
                g2d.drawRect(x, y, width, height);

                if (drawLabel && !label.isBlank()) {
                    drawTopLabel(g2d, label, x, y, width, color);
                }
            } finally {
                g2d.dispose();
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error drawing rectangle: " + e.getMessage());
        }
    }

    private void drawTopLabel(Graphics2D g2d, String label, int x, int y, int width, Color color) {
        g2d.setFont(LABEL_FONT);
        FontMetrics metrics = g2d.getFontMetrics();
        int labelHeight = metrics.getHeight() + (LABEL_PADDING_Y * 2);
        int labelY = Math.max(0, y - labelHeight);
        int labelWidth = Math.max(1, width);
        int availableTextWidth = Math.max(1, labelWidth - (LABEL_PADDING_X * 2));
        String displayLabel = truncateToWidth(label, metrics, availableTextWidth);

        g2d.setColor(color);
        g2d.fillRect(x, labelY, labelWidth, labelHeight);
        g2d.setColor(getContrastingColor(color));
        g2d.drawString(displayLabel, x + LABEL_PADDING_X, labelY + LABEL_PADDING_Y + metrics.getAscent());
    }

    private String truncateToWidth(String text, FontMetrics metrics, int maxWidth) {
        if (metrics.stringWidth(text) <= maxWidth) {
            return text;
        }

        String suffix = "...";
        int suffixWidth = metrics.stringWidth(suffix);
        if (suffixWidth > maxWidth) {
            return "";
        }

        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end)) + suffixWidth > maxWidth) {
            end--;
        }
        return text.substring(0, end) + suffix;
    }

    private Color getContrastingColor(Color color) {
        double luminance = (0.299 * color.getRed()) + (0.587 * color.getGreen()) + (0.114 * color.getBlue());
        return luminance > 128 ? Color.BLACK : Color.WHITE;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}
