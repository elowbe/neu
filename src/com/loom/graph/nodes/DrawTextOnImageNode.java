package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.BasicStroke;
import java.awt.image.BufferedImage;
import java.awt.font.TextLayout;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;

public class DrawTextOnImageNode extends Node {
    {
        nodeDescription = "Draws multiline text onto a copy of an image at the requested position, using the supplied font, fill and outline colors, outline width, justification, and line spacing.";
    }


    public DrawTextOnImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Font.class, "font", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "textColor", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "outlineColor", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "outlineWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "justification", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "lineSpacing", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        String text = getAttributeValueAs("text", String.class);
        Double x = getAttributeValueAs("x", Double.class);
        Double y = getAttributeValueAs("y", Double.class);
        Font font = getAttributeValueAs("font", Font.class);
        Color textColor = getAttributeValueAs("textColor", Color.class);
        Color outlineColor = getAttributeValueAs("outlineColor", Color.class);
        Double outlineWidth = getAttributeValueAs("outlineWidth", Double.class);
        String justification = getAttributeValueAs("justification", String.class);
        Double lineSpacing = getAttributeValueAs("lineSpacing", Double.class);

        if (inputImage == null || text == null || x == null || y == null || font == null || 
            textColor == null || outlineColor == null || outlineWidth == null || justification == null || lineSpacing == null) {
            setError("One or more required inputs are null");
            return;
        }

        try {
            BufferedImage outputImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = outputImage.createGraphics();
            g.drawImage(inputImage, 0, 0, null);
            g.setFont(font);

            FontRenderContext frc = g.getFontRenderContext();
            List<TextLayout> layouts = new ArrayList<>();
            double totalHeight = 0;
            double maxWidth = 0;

            String[] lines = text.split("\\R"); // Split the text into lines
            for (String line : lines) {
                TextLayout layout = new TextLayout(line, font, frc);
                layouts.add(layout);
                totalHeight += layout.getBounds().getHeight() + lineSpacing;
                maxWidth = Math.max(maxWidth, layout.getBounds().getWidth());
            }

            totalHeight -= lineSpacing; // Remove extra spacing after last line

            int startX = calculateStartX(x, maxWidth, inputImage.getWidth());
            int startY = calculateStartY(y, totalHeight, inputImage.getHeight());

            for (int i = 0; i < layouts.size(); i++) {
                TextLayout layout = layouts.get(i);
                Rectangle2D bounds = layout.getBounds();

                double lineX = startX;
                if (justification.equalsIgnoreCase("center")) {
                    lineX += (maxWidth - bounds.getWidth()) / 2;
                } else if (justification.equalsIgnoreCase("right")) {
                    lineX += maxWidth - bounds.getWidth();
                }

                double lineY = startY + i * (bounds.getHeight() + lineSpacing) + layout.getAscent();

                // Draw outline
                g.setColor(outlineColor);
                g.setStroke(new BasicStroke(outlineWidth.floatValue(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(layout.getOutline(AffineTransform.getTranslateInstance(lineX, lineY)));

                // Draw text
                g.setColor(textColor);
                layout.draw(g, (float) lineX, (float) lineY);
            }

            g.dispose();
            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error processing image: " + e.getMessage());
        }
    }

    private int calculateStartX(double x, double textWidth, int imageWidth) {
        if (x < 1) {
            return (int) (x * imageWidth - textWidth / 2);
        }
        return (int) x;
    }

    private int calculateStartY(double y, double textHeight, int imageHeight) {
        if (y < 1) {
            return (int) (y * imageHeight - textHeight / 2);
        }
        return (int) y;
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}