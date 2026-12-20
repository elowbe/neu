package com.jinteractive.main;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.geom.Rectangle2D;
import java.text.CharacterIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A FontMetrics subclass that correctly calculates string dimensions
 * when using FontFallbackGraphics2D with multiple fallback fonts.
 */
public class FontFallbackFontMetrics extends FontMetrics {
    private final FontMetrics primaryMetrics;
    private final List<FontMetrics> fallbackMetrics;
    private final List<String> fallbackFontNames;
    private final Graphics graphics;
    
    public FontFallbackFontMetrics(Graphics graphics, Font primaryFont, String... fallbackFontNames) {
        super(primaryFont);
        this.graphics = graphics;
        this.fallbackFontNames = new ArrayList<>(Arrays.asList(fallbackFontNames));
        this.primaryMetrics = graphics.getFontMetrics(primaryFont);
        this.fallbackMetrics = new ArrayList<>();
        
        // Create FontMetrics for each fallback font
        for (String fontName : fallbackFontNames) {
            Font fallbackFont = new Font(fontName, primaryFont.getStyle(), primaryFont.getSize());
            this.fallbackMetrics.add(graphics.getFontMetrics(fallbackFont));
        }
    }
    
    /**
     * Finds the appropriate FontMetrics for a given character
     */
    private FontMetrics getFontMetricsForCharacter(char c) {
        // Check primary font first
        if (getFont().canDisplay(c)) {
            return primaryMetrics;
        }
        
        // Check fallback fonts
        for (int i = 0; i < fallbackMetrics.size(); i++) {
            FontMetrics metrics = fallbackMetrics.get(i);
            if (metrics.getFont().canDisplay(c)) {
                return metrics;
            }
        }
        
        // If no font can display the character, return primary metrics
        return primaryMetrics;
    }
    
    @Override
    public int stringWidth(String str) {
        if (str == null || str.isEmpty()) {
            return 0;
        }
        
        int totalWidth = 0;
        StringBuilder currentSegment = new StringBuilder();
        FontMetrics currentSegmentMetrics = null;
        
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            FontMetrics charMetrics = getFontMetricsForCharacter(c);
            
            // If this is the first character or the font changed
            if (currentSegmentMetrics == null || !charMetrics.equals(currentSegmentMetrics)) {
                // Calculate width of current segment if it's not empty
                if (currentSegment.length() > 0) {
                    totalWidth += currentSegmentMetrics.stringWidth(currentSegment.toString());
                    currentSegment.setLength(0);
                }
                
                currentSegmentMetrics = charMetrics;
            }
            
            currentSegment.append(c);
        }
        
        // Calculate width of the final segment
        if (currentSegment.length() > 0) {
            totalWidth += currentSegmentMetrics.stringWidth(currentSegment.toString());
        }
        
        return totalWidth;
    }
    
    @Override
    public int charsWidth(char[] data, int off, int len) {
        if (data == null || len <= 0 || off < 0 || off + len > data.length) {
            return 0;
        }
        
        return stringWidth(new String(data, off, len));
    }
    
    @Override
    public int charWidth(char ch) {
        FontMetrics metrics = getFontMetricsForCharacter(ch);
        return metrics.charWidth(ch);
    }
    
    @Override
    public int charWidth(int codePoint) {
        if (Character.isValidCodePoint(codePoint)) {
            if (Character.isBmpCodePoint(codePoint)) {
                return charWidth((char) codePoint);
            } else {
                // Handle supplementary characters
                char[] chars = Character.toChars(codePoint);
                return stringWidth(new String(chars));
            }
        }
        return 0;
    }
    
    @Override
    public Rectangle2D getStringBounds(String str, Graphics context) {
        if (str == null || str.isEmpty()) {
            return new Rectangle2D.Float(0, 0, 0, 0);
        }
        
        int width = stringWidth(str);
        int height = getHeight();
        int ascent = getAscent();
        
        return new Rectangle2D.Float(0, -ascent, width, height);
    }
    
    @Override
    public Rectangle2D getStringBounds(char[] chars, int beginIndex, int limit, Graphics context) {
        if (chars == null || limit <= beginIndex || beginIndex < 0 || limit > chars.length) {
            return new Rectangle2D.Float(0, 0, 0, 0);
        }
        
        String str = new String(chars, beginIndex, limit - beginIndex);
        return getStringBounds(str, context);
    }
    
    @Override
    public Rectangle2D getStringBounds(CharacterIterator ci, int beginIndex, int limit, Graphics context) {
        if (ci == null || limit <= beginIndex) {
            return new Rectangle2D.Float(0, 0, 0, 0);
        }
        
        StringBuilder sb = new StringBuilder();
        ci.setIndex(beginIndex);
        for (int i = beginIndex; i < limit && ci.current() != CharacterIterator.DONE; i++) {
            sb.append(ci.current());
            ci.next();
        }
        
        return getStringBounds(sb.toString(), context);
    }
    
    // For these metrics, we use the primary font as the baseline
    // since mixing different font metrics for height/ascent/descent 
    // could lead to inconsistent line spacing
    
    @Override
    public int getHeight() {
        return primaryMetrics.getHeight();
    }
    
    @Override
    public int getAscent() {
        return primaryMetrics.getAscent();
    }
    
    @Override
    public int getDescent() {
        return primaryMetrics.getDescent();
    }
    
    @Override
    public int getLeading() {
        return primaryMetrics.getLeading();
    }
    
    @Override
    public int getMaxAscent() {
        return primaryMetrics.getMaxAscent();
    }
    
    @Override
    public int getMaxDescent() {
        return primaryMetrics.getMaxDescent();
    }
    
    @Override
    public int getMaxAdvance() {
        return primaryMetrics.getMaxAdvance();
    }
    
    @Override
    public LineMetrics getLineMetrics(String str, Graphics context) {
        return primaryMetrics.getLineMetrics(str, context);
    }
    
    @Override
    public LineMetrics getLineMetrics(String str, int beginIndex, int limit, Graphics context) {
        return primaryMetrics.getLineMetrics(str, beginIndex, limit, context);
    }
    
    @Override
    public LineMetrics getLineMetrics(char[] chars, int beginIndex, int limit, Graphics context) {
        return primaryMetrics.getLineMetrics(chars, beginIndex, limit, context);
    }
    
    @Override
    public LineMetrics getLineMetrics(CharacterIterator ci, int beginIndex, int limit, Graphics context) {
        return primaryMetrics.getLineMetrics(ci, beginIndex, limit, context);
    }
    
    @Override
    public boolean hasUniformLineMetrics() {
        return primaryMetrics.hasUniformLineMetrics();
    }
    
    /**
     * Factory method to create FontFallbackFontMetrics from a FontFallbackGraphics2D
     */
    public static FontFallbackFontMetrics create(FontFallbackGraphics2D fallbackGraphics, String... fallbackFontNames) {
        Font currentFont = fallbackGraphics.getFont();
        return new FontFallbackFontMetrics(fallbackGraphics, currentFont, fallbackFontNames);
    }
}