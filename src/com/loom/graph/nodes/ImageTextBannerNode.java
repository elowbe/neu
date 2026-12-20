package com.loom.graph.nodes;
import java.awt.Color;
import java.awt.Font; 
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageTextBannerNode extends Node {
    {
        nodeDescription = "Adds a black banner below an image and draws wrapped white text in it. Uses an explicit font size or, for a nonpositive size, fits text into a fixed-height banner.";
    }

    private static final int PADDING = 10; // Padding around text in pixels
    private static final Font DEFAULT_FONT = new Font("Arial", Font.PLAIN, 24);
    private static final int MIN_FONT_SIZE = 12; // Minimum font size when auto-sizing
    private static final int MAX_FONT_SIZE = 24; // Maximum font size when auto-sizing
    private static final int FIXED_BANNER_HEIGHT = 80; // Fixed banner height when auto-sizing
    
    public ImageTextBannerNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "fontSize", IOState.INPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        String text = getAttributeValueAs("text", String.class);
        Integer fontSize = getAttributeValueAs("fontSize", Integer.class);
        
        if (inputImage == null || text == null) {
            setError("Input image and text are required");
            return;
        }

        try {
            // Create font and determine banner height
            Font font;
            int bannerHeight;
            int imageWidth = inputImage.getWidth();
            
            if (fontSize != null && fontSize <= 0) {
                // Auto-calculate optimal font size for fixed banner height
                font = calculateOptimalFontForFixedHeight(text, imageWidth, FIXED_BANNER_HEIGHT);
                bannerHeight = FIXED_BANNER_HEIGHT;
            } else {
                // Use specified or default font size, calculate height accordingly
                font = fontSize != null ? 
                    new Font("Arial", Font.PLAIN, fontSize) : 
                    DEFAULT_FONT;
                bannerHeight = calculateBannerHeight(text, font, imageWidth);
            }
            
            // Create new image with increased height to accommodate banner
            BufferedImage newImage = new BufferedImage(
                imageWidth,
                inputImage.getHeight() + bannerHeight,  // Add banner height to total height
                BufferedImage.TYPE_INT_ARGB
            );
            
            Graphics2D g2d = newImage.createGraphics();
            
            // Enable anti-aliasing
            g2d.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON
            );
            
            // Draw original image at the top (y=0)
            g2d.drawImage(inputImage, 0, 0, null);
            
            // Draw black background for text banner at the bottom
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, inputImage.getHeight(), 
                imageWidth, bannerHeight);
            
            // Draw text in the banner area
            g2d.setColor(Color.WHITE);
            g2d.setFont(font);
            
            FontMetrics metrics = g2d.getFontMetrics();
            int textY = inputImage.getHeight() + 
                ((bannerHeight + metrics.getAscent()) / 2);
            
            // Draw text centered in the banner
            drawCenteredText(g2d, text, imageWidth, textY);
            
            g2d.dispose();
            
            setAttributeValue("outputImage", newImage);
            setAttributeValue("error", null);
            
        } catch (Exception e) {
            setError("Error adding text banner: " + e.getMessage());
        }
    }
    
    /**
     * Calculate the optimal font size for the given text that fits within a fixed banner height.
     * For single lines: Scales font size to maximize width usage (text fills the width).
     * For multi-line: Finds largest font size where wrapped text fits within available height.
     */
    private Font calculateOptimalFontForFixedHeight(String text, int imageWidth, int fixedBannerHeight) {
        int availableWidth = imageWidth - (PADDING * 2);
        int availableHeight = fixedBannerHeight - (PADDING * 2);
        
        // First, try to find the largest font size where text fits on a single line
        int singleLineFontSize = findMaxSingleLineFontSize(text, availableWidth);
        
        // Check if single line fits within height constraint
        Font singleLineFont = new Font("Arial", Font.PLAIN, singleLineFontSize);
        if (fontFitsVertically(singleLineFont, availableHeight)) {
            return singleLineFont;
        }
        
        // If single line is too tall, use multi-line approach
        return findMaxMultiLineFontSize(text, availableWidth, availableHeight);
    }
    
    /**
     * Find the largest font size where the text fits on a single line within the given width.
     * This maximizes width utilization for short text.
     */
    private int findMaxSingleLineFontSize(String text, int maxWidth) {
        int low = MIN_FONT_SIZE;
        int high = MAX_FONT_SIZE;
        int bestSize = MIN_FONT_SIZE;
        
        while (low <= high) {
            int midSize = (low + high) / 2;
            Font testFont = new Font("Arial", Font.PLAIN, midSize);
            
            // Create temporary image for text measurements
            BufferedImage temp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = temp.createGraphics();
            g2d.setFont(testFont);
            FontMetrics metrics = g2d.getFontMetrics();
            g2d.dispose();
            
            if (metrics.stringWidth(text) <= maxWidth) {
                // Text fits on single line, try larger font
                bestSize = midSize;
                low = midSize + 1;
            } else {
                // Text too wide, try smaller font
                high = midSize - 1;
            }
        }
        
        return bestSize;
    }
    
    /**
     * Find the largest font size where wrapped text fits within height constraint.
     */
    private Font findMaxMultiLineFontSize(String text, int maxWidth, int maxHeight) {
        int low = MIN_FONT_SIZE;
        int high = MAX_FONT_SIZE;
        int bestSize = MIN_FONT_SIZE;
        
        while (low <= high) {
            int midSize = (low + high) / 2;
            Font testFont = new Font("Arial", Font.PLAIN, midSize);
            
            // Calculate wrapped text height
            List<String> wrappedLines = wrapText(text, testFont, maxWidth);
            
            BufferedImage temp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = temp.createGraphics();
            g2d.setFont(testFont);
            FontMetrics metrics = g2d.getFontMetrics();
            g2d.dispose();
            
            int totalHeight = wrappedLines.size() * metrics.getHeight();
            
            if (totalHeight <= maxHeight) {
                // Wrapped text fits, try larger font
                bestSize = midSize;
                low = midSize + 1;
            } else {
                // Wrapped text too tall, try smaller font
                high = midSize - 1;
            }
        }
        
        return new Font("Arial", Font.PLAIN, bestSize);
    }
    
    /**
     * Check if a font's height fits within the available vertical space.
     */
    private boolean fontFitsVertically(Font font, int maxHeight) {
        BufferedImage temp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = temp.createGraphics();
        g2d.setFont(font);
        FontMetrics metrics = g2d.getFontMetrics();
        g2d.dispose();
        
        return metrics.getHeight() <= maxHeight;
    }
    
    private int calculateBannerHeight(String text, Font font, int maxWidth) {
        // Create temporary image for text measurements
        BufferedImage temp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = temp.createGraphics();
        g2d.setFont(font);
        FontMetrics metrics = g2d.getFontMetrics();
        g2d.dispose();
        
        // Wrap text and calculate height for multiple lines
        List<String> wrappedLines = wrapText(text, font, maxWidth - (PADDING * 2));
        int lineHeight = metrics.getHeight();
        int totalTextHeight = wrappedLines.size() * lineHeight;
        
        // Calculate height with padding
        return totalTextHeight + (PADDING * 2);
    }
    
    private List<String> wrapText(String text, Font font, int maxWidth) {
        List<String> lines = new ArrayList<>();
        
        // Create temporary image for text measurements
        BufferedImage temp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = temp.createGraphics();
        g2d.setFont(font);
        FontMetrics metrics = g2d.getFontMetrics();
        g2d.dispose();
        
        String[] words = text.split("\\s+");
        StringBuilder currentLine = new StringBuilder();
        
        for (String word : words) {
            String testLine = currentLine.toString() + (currentLine.length() > 0 ? " " : "") + word;
            int testWidth = metrics.stringWidth(testLine);
            
            if (testWidth <= maxWidth) {
                currentLine.append(currentLine.length() > 0 ? " " : "").append(word);
            } else {
                if (currentLine.length() > 0) {
                    lines.add(currentLine.toString());
                    currentLine = new StringBuilder(word);
                } else {
                    // Word is too long for one line, break it
                    lines.add(word);
                }
            }
        }
        
        if (currentLine.length() > 0) {
            lines.add(currentLine.toString());
        }
        
        return lines;
    }
    
    private void drawCenteredText(Graphics2D g2d, String text, int width, int y) {
        FontMetrics metrics = g2d.getFontMetrics();
        List<String> wrappedLines = wrapText(text, g2d.getFont(), width - (PADDING * 2));
        
        int lineHeight = metrics.getHeight();
        int startY = y - ((wrappedLines.size() - 1) * lineHeight) / 2;
        
        for (int i = 0; i < wrappedLines.size(); i++) {
            String line = wrappedLines.get(i);
            int x = (width - metrics.stringWidth(line)) / 2;
            int lineY = startY + (i * lineHeight);
            g2d.drawString(line, x, lineY);
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}

