package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;

public class NeoTextEditor extends Display implements ValuableDisplay {
    private StringBuilder text;
    private int cursorPosition;
    private int selectionStart;
    private int selectionEnd;
    private boolean hasSelection;
    private long lastBlinkTime;
    private boolean cursorVisible;
    private int wrapWidth;
    private boolean isDragging;
    private int dragStartPosition;
    
    // Syntax highlighting
    private String language;
    private Map<String, Color> syntaxColors;
    private List<SyntaxRule> syntaxRules;
    private Color backgroundColor = new Color(40, 40, 40);
    private Color textColor = Color.WHITE;
    private Color selectionColor = new Color(75, 110, 175, 128);
    private Color cursorColor = Color.WHITE;
    
    // Keyboard handling
    private KeyHandler keyHandler;
    
    public NeoTextEditor(Camera camera, Font font, String initialText, int wrapWidth, String language) {
        super(camera.graphicsPanel, camera, new Box());
        this.text = new StringBuilder(initialText);
        this.wrapWidth = wrapWidth;
        this.language = language;
        this.font = font;
        this.cursorPosition = 0;
        this.selectionStart = 0;
        this.selectionEnd = 0;
        this.hasSelection = false;
        this.lastBlinkTime = System.currentTimeMillis();
        this.cursorVisible = true;
        this.isDragging = false;
        
        // Initialize keyboard handler
        this.keyHandler = new KeyHandler();
        
        loadSyntaxHighlighting();
    }
    
    private void loadSyntaxHighlighting() {
        syntaxColors = new HashMap<>();
        syntaxRules = new ArrayList<>();
        
        try {
            File styleFile = new File("./codestyles/" + language + ".json");
            if (styleFile.exists()) {
                FileReader reader = new FileReader(styleFile);
                StringBuilder content = new StringBuilder();
                int ch;
                while ((ch = reader.read()) != -1) {
                    content.append((char) ch);
                }
                reader.close();
                
                JSONObject config = new JSONObject(content.toString());
                
                // Load colors
                if (config.has("colors")) {
                    JSONObject colors = config.getJSONObject("colors");
                    for (String key : colors.keySet()) {
                        String hexColor = colors.getString(key);
                        syntaxColors.put(key, Color.decode(hexColor));
                    }
                }
                
                // Load syntax rules
                if (config.has("rules")) {
                    JSONArray rules = config.getJSONArray("rules");
                    for (int i = 0; i < rules.length(); i++) {
                        JSONObject rule = rules.getJSONObject(i);
                        String pattern = rule.getString("pattern");
                        String colorKey = rule.getString("color");
                        Color color = syntaxColors.getOrDefault(colorKey, textColor);
                        syntaxRules.add(new SyntaxRule(Pattern.compile(pattern), color));
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("Could not load syntax highlighting for " + language + ": " + e.getMessage());
        }
        
        // Default colors if not loaded
        if (syntaxColors.isEmpty()) {
            syntaxColors.put("keyword", new Color(86, 156, 214));
            syntaxColors.put("string", new Color(206, 145, 120));
            syntaxColors.put("comment", new Color(106, 153, 85));
            syntaxColors.put("number", new Color(181, 206, 168));
        }
    }
    
    @Override
    public void draw(Graphics2D g2d) {
        Font savedFont = g2d.getFont();
        g2d.setFont(font);
        
        // Update cursor blinking
        long currentTime = System.currentTimeMillis();
        if (currentTime - lastBlinkTime > 500) {
            cursorVisible = !cursorVisible;
            lastBlinkTime = currentTime;
        }
        
        FontMetrics fm = g2d.getFontMetrics();
        int lineHeight = fm.getHeight();
        int padding = 10;
        
        String[] lines = wrapText(text.toString(), fm, wrapWidth - padding * 2);
        
        int maxWidth = 0;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, fm.stringWidth(line));
        }
        
        int totalHeight = lineHeight * lines.length + padding * 2;
        int totalWidth = Math.max(maxWidth + padding * 2, wrapWidth);
        
        bounds.size.x = totalWidth;
        bounds.size.y = totalHeight;
        
        // Draw background
        RoundRectangle2D rect = new RoundRectangle2D.Float(0, 0, totalWidth, totalHeight, 15, 15);
        g2d.setColor(backgroundColor);
        g2d.fill(rect);
        
        // Draw selection if present
        if (hasSelection) {
            drawSelection(g2d, lines, fm, padding, lineHeight);
        }
        
        // Draw text with syntax highlighting
        drawTextWithHighlighting(g2d, lines, fm, padding, lineHeight);
        
        // Draw cursor
        if (cursorVisible && !hasSelection) {
            drawCursor(g2d, lines, fm, padding, lineHeight);
        }
        
        g2d.setFont(savedFont);
    }
    
    private String[] wrapText(String text, FontMetrics fm, int maxWidth) {
        List<String> lines = new ArrayList<>();
        String[] paragraphs = text.split("\n", -1);
        
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                lines.add("");
                continue;
            }
            
            String[] words = paragraph.split(" ");
            StringBuilder currentLine = new StringBuilder();
            
            for (String word : words) {
                String testLine = currentLine.length() == 0 ? word : currentLine + " " + word;
                if (fm.stringWidth(testLine) <= maxWidth) {
                    currentLine = new StringBuilder(testLine);
                } else {
                    if (currentLine.length() > 0) {
                        lines.add(currentLine.toString());
                        currentLine = new StringBuilder(word);
                    } else {
                        lines.add(word);
                    }
                }
            }
            if (currentLine.length() > 0) {
                lines.add(currentLine.toString());
            }
        }
        
        return lines.toArray(new String[0]);
    }
    
    private void drawSelection(Graphics2D g2d, String[] lines, FontMetrics fm, int padding, int lineHeight) {
        g2d.setColor(selectionColor);
        
        int start = Math.min(selectionStart, selectionEnd);
        int end = Math.max(selectionStart, selectionEnd);
        
        int currentPos = 0;
        int lineY = padding + fm.getAscent();
        
        for (String line : lines) {
            int lineStart = currentPos;
            int lineEnd = currentPos + line.length();
            
            if (end >= lineStart && start <= lineEnd) {
                int selStart = Math.max(start - lineStart, 0);
                int selEnd = Math.min(end - lineStart, line.length());
                
                if (selStart < selEnd) {
                    String beforeSel = line.substring(0, selStart);
                    String selection = line.substring(selStart, selEnd);
                    
                    int selX = padding + fm.stringWidth(beforeSel);
                    int selWidth = fm.stringWidth(selection);
                    
                    g2d.fillRect(selX, lineY - fm.getAscent(), selWidth, lineHeight);
                }
            }
            
            currentPos = lineEnd + 1; // +1 for newline
            lineY += lineHeight;
        }
    }
    
    private void drawTextWithHighlighting(Graphics2D g2d, String[] lines, FontMetrics fm, int padding, int lineHeight) {
        int lineY = padding + fm.getAscent();
        
        for (String line : lines) {
            if (syntaxRules.isEmpty()) {
                g2d.setColor(textColor);
                g2d.drawString(line, padding, lineY);
            } else {
                drawHighlightedLine(g2d, line, padding, lineY, fm);
            }
            lineY += lineHeight;
        }
    }
    
    private void drawHighlightedLine(Graphics2D g2d, String line, int x, int y, FontMetrics fm) {
        List<ColoredSegment> segments = new ArrayList<>();
        boolean[] highlighted = new boolean[line.length()];
        
        // Apply syntax rules
        for (SyntaxRule rule : syntaxRules) {
            Matcher matcher = rule.pattern.matcher(line);
            while (matcher.find()) {
                int start = matcher.start();
                int end = matcher.end();
                segments.add(new ColoredSegment(start, end, rule.color));
                for (int i = start; i < end && i < highlighted.length; i++) {
                    highlighted[i] = true;
                }
            }
        }
        
        // Add default colored segments for unhighlighted text
        int start = 0;
        for (int i = 0; i <= line.length(); i++) {
            if (i == line.length() || (i < highlighted.length && highlighted[i])) {
                if (i > start) {
                    segments.add(new ColoredSegment(start, i, textColor));
                }
                if (i < line.length() && highlighted[i]) {
                    while (i < line.length() && highlighted[i]) i++;
                    start = i;
                } else {
                    start = i + 1;
                }
            }
        }
        
        // Sort segments by start position
        segments.sort((a, b) -> Integer.compare(a.start, b.start));
        
        // Draw segments
        int currentX = x;
        int pos = 0;
        
        for (ColoredSegment segment : segments) {
            if (segment.start > pos) {
                // Fill gap with default color
                String gap = line.substring(pos, segment.start);
                g2d.setColor(textColor);
                g2d.drawString(gap, currentX, y);
                currentX += fm.stringWidth(gap);
            }
            
            String text = line.substring(segment.start, segment.end);
            g2d.setColor(segment.color);
            g2d.drawString(text, currentX, y);
            currentX += fm.stringWidth(text);
            pos = segment.end;
        }
        
        // Draw remaining text
        if (pos < line.length()) {
            String remaining = line.substring(pos);
            g2d.setColor(textColor);
            g2d.drawString(remaining, currentX, y);
        }
    }
    
    private void drawCursor(Graphics2D g2d, String[] lines, FontMetrics fm, int padding, int lineHeight) {
        g2d.setColor(cursorColor);
        
        int currentPos = 0;
        int lineY = padding + fm.getAscent();
        
        for (String line : lines) {
            if (cursorPosition >= currentPos && cursorPosition <= currentPos + line.length()) {
                int posInLine = cursorPosition - currentPos;
                String beforeCursor = line.substring(0, posInLine);
                int cursorX = padding + fm.stringWidth(beforeCursor);
                
                g2d.fillRect(cursorX, lineY - fm.getAscent(), 2, lineHeight);
                return;
            }
            currentPos += line.length() + 1; // +1 for newline
            lineY += lineHeight;
        }
    }
    
    // Mouse position to text position conversion
    private int getTextPositionFromMouse(Vector2D mouse, String[] lines, FontMetrics fm, int padding, int lineHeight) {
        int mouseX = (int) mouse.x;
        int mouseY = (int) mouse.y;
        
        int currentPos = 0;
        int lineY = padding + fm.getAscent();
        
        for (int lineIndex = 0; lineIndex < lines.length; lineIndex++) {
            String line = lines[lineIndex];
            
            // Check if mouse is on this line
            if (mouseY >= lineY - fm.getAscent() && mouseY <= lineY + fm.getDescent()) {
                // Find position within the line
                int bestPos = 0;
                int bestDistance = Math.abs(mouseX - padding);
                
                for (int i = 0; i <= line.length(); i++) {
                    String beforePos = line.substring(0, i);
                    int posX = padding + fm.stringWidth(beforePos);
                    int distance = Math.abs(mouseX - posX);
                    
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        bestPos = i;
                    }
                }
                
                return currentPos + bestPos;
            }
            
            currentPos += line.length() + 1; // +1 for newline
            lineY += lineHeight;
        }
        
        // Mouse is beyond all lines, return end of text
        return text.length();
    }
    
    // Text editing methods to be called from key events
    public void insertText(String insertText) {
        if (hasSelection) {
            deleteSelection();
        }
        text.insert(cursorPosition, insertText);
        cursorPosition += insertText.length();
        resetCursorBlink();
    }
    
    public void deleteChar() {
        if (hasSelection) {
            deleteSelection();
        } else if (cursorPosition > 0) {
            text.deleteCharAt(cursorPosition - 1);
            cursorPosition--;
        }
        resetCursorBlink();
    }
    
    public void deleteForward() {
        if (hasSelection) {
            deleteSelection();
        } else if (cursorPosition < text.length()) {
            text.deleteCharAt(cursorPosition);
        }
        resetCursorBlink();
    }
    
    public void moveCursor(int delta) {
        cursorPosition = Math.max(0, Math.min(text.length(), cursorPosition + delta));
        clearSelection();
        resetCursorBlink();
    }
    
    public void moveCursorWithSelection(int delta) {
        if (!hasSelection) {
            selectionStart = cursorPosition;
            hasSelection = true;
        }
        cursorPosition = Math.max(0, Math.min(text.length(), cursorPosition + delta));
        selectionEnd = cursorPosition;
        if (selectionStart == selectionEnd) {
            clearSelection();
        }
        resetCursorBlink();
    }
    
    public void selectAll() {
        selectionStart = 0;
        selectionEnd = text.length();
        cursorPosition = text.length();
        hasSelection = true;
        resetCursorBlink();
    }
    
    public void clearSelection() {
        hasSelection = false;
        selectionStart = 0;
        selectionEnd = 0;
    }
    
    public void copy() {
        if (hasSelection) {
            int start = Math.min(selectionStart, selectionEnd);
            int end = Math.max(selectionStart, selectionEnd);
            String selectedText = text.substring(start, end);
            
            StringSelection selection = new StringSelection(selectedText);
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            clipboard.setContents(selection, null);
        }
    }
    
    public void cut() {
        copy();
        deleteSelection();
    }
    
    public void paste() {
        try {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            String pasteText = (String) clipboard.getData(DataFlavor.stringFlavor);
            if (pasteText != null) {
                insertText(pasteText);
            }
        } catch (Exception e) {
            System.err.println("Error pasting: " + e.getMessage());
        }
    }
    
    private void deleteSelection() {
        if (!hasSelection) return;
        
        int start = Math.min(selectionStart, selectionEnd);
        int end = Math.max(selectionStart, selectionEnd);
        
        text.delete(start, end);
        cursorPosition = start;
        clearSelection();
    }
    
    private void resetCursorBlink() {
        cursorVisible = true;
        lastBlinkTime = System.currentTimeMillis();
    }
    
    @Override
    public void think(Float delta) {
        // Update logic if needed
    }

    @Override
    public void onFocus() {
        resetCursorBlink();
        // Add key listener when focused
        if (graphicsPanel != null && !graphicsPanel.getKeyListeners().equals(keyHandler)) {
            graphicsPanel.addKeyListener(keyHandler);
            graphicsPanel.setFocusable(true);
            graphicsPanel.requestFocus();
        }
    }
    
    public void onBlur() {
        // Remove key listener when not focused
        if (graphicsPanel != null) {
            graphicsPanel.removeKeyListener(keyHandler);
        }
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (button == ButtonType.LEFT && isHovered()) {
            FontMetrics fm = graphicsPanel.getGraphics().getFontMetrics(font);
            int lineHeight = fm.getHeight();
            int padding = 10;
            String[] lines = wrapText(text.toString(), fm, wrapWidth - padding * 2);
            
            int clickPosition = getTextPositionFromMouse(mouse, lines, fm, padding, lineHeight);
            
            if (!isDragging) {
                cursorPosition = clickPosition;
                clearSelection();
                isDragging = true;
                dragStartPosition = clickPosition;
            }
            
            resetCursorBlink();
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        if (button == ButtonType.LEFT) {
            isDragging = false;
        }
    }
    
    public void onMouseDrag(Vector2D mouse) {
        if (isDragging) {
            FontMetrics fm = graphicsPanel.getGraphics().getFontMetrics(font);
            int lineHeight = fm.getHeight();
            int padding = 10;
            String[] lines = wrapText(text.toString(), fm, wrapWidth - padding * 2);
            
            int dragPosition = getTextPositionFromMouse(mouse, lines, fm, padding, lineHeight);
            
            if (dragPosition != dragStartPosition) {
                selectionStart = dragStartPosition;
                selectionEnd = dragPosition;
                cursorPosition = dragPosition;
                hasSelection = true;
            } else {
                clearSelection();
                cursorPosition = dragPosition;
            }
            
            resetCursorBlink();
        }
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        // Handle scrolling if needed for large text
    }

    @Override
    public boolean onScreen() {
        return true;
    }

    @Override
    public Object getValue() {
        return text.toString();
    }

    @Override
    public void setValue(Object value) {
        text = new StringBuilder(value.toString().replace("\t", "    "));
        cursorPosition = text.toString().length();
        clearSelection();
        resetCursorBlink();
    }
    
    // Getters and setters
    public String getText() {
        return text.toString();
    }
    
    public void setText(String newText) {
        text = new StringBuilder(newText);
        cursorPosition = Math.min(cursorPosition, text.length());
        clearSelection();
        resetCursorBlink();
    }
    
    public String getLanguage() {
        return language;
    }
    
    public void setLanguage(String language) {
        this.language = language;
        loadSyntaxHighlighting();
    }
    
    // Keyboard Handler
    private class KeyHandler extends KeyAdapter {
        @Override
        public void keyPressed(KeyEvent e) {
            int keyCode = e.getKeyCode();
            boolean ctrlPressed = e.isControlDown();
            boolean shiftPressed = e.isShiftDown();
            
            switch (keyCode) {
                case KeyEvent.VK_LEFT:
                    if (shiftPressed) {
                        moveCursorWithSelection(-1);
                    } else if (ctrlPressed) {
                        // Move to previous word
                        int newPos = findPreviousWordBoundary();
                        moveCursor(newPos - cursorPosition);
                    } else {
                        moveCursor(-1);
                    }
                    break;
                    
                case KeyEvent.VK_RIGHT:
                    if (shiftPressed) {
                        moveCursorWithSelection(1);
                    } else if (ctrlPressed) {
                        // Move to next word
                        int newPos = findNextWordBoundary();
                        moveCursor(newPos - cursorPosition);
                    } else {
                        moveCursor(1);
                    }
                    break;
                    
                case KeyEvent.VK_UP:
                    // Move cursor up one line
                    moveCursorVertical(-1, shiftPressed);
                    break;
                    
                case KeyEvent.VK_DOWN:
                    // Move cursor down one line
                    moveCursorVertical(1, shiftPressed);
                    break;
                    
                case KeyEvent.VK_HOME:
                    if (ctrlPressed) {
                        // Move to beginning of text
                        if (shiftPressed) {
                            moveCursorWithSelection(-cursorPosition);
                        } else {
                            moveCursor(-cursorPosition);
                        }
                    } else {
                        // Move to beginning of line
                        int lineStart = findLineStart();
                        if (shiftPressed) {
                            moveCursorWithSelection(lineStart - cursorPosition);
                        } else {
                            moveCursor(lineStart - cursorPosition);
                        }
                    }
                    break;
                    
                case KeyEvent.VK_END:
                    if (ctrlPressed) {
                        // Move to end of text
                        if (shiftPressed) {
                            moveCursorWithSelection(text.length() - cursorPosition);
                        } else {
                            moveCursor(text.length() - cursorPosition);
                        }
                    } else {
                        // Move to end of line
                        int lineEnd = findLineEnd();
                        if (shiftPressed) {
                            moveCursorWithSelection(lineEnd - cursorPosition);
                        } else {
                            moveCursor(lineEnd - cursorPosition);
                        }
                    }
                    break;
                    
                case KeyEvent.VK_BACK_SPACE:
                    if (ctrlPressed) {
                        // Delete previous word
                        if (!hasSelection) {
                            int wordStart = findPreviousWordBoundary();
                            selectionStart = wordStart;
                            selectionEnd = cursorPosition;
                            hasSelection = true;
                        }
                        deleteSelection();
                    } else {
                        deleteChar();
                    }
                    break;
                    
                case KeyEvent.VK_DELETE:
                    if (ctrlPressed) {
                        // Delete next word
                        if (!hasSelection) {
                            int wordEnd = findNextWordBoundary();
                            selectionStart = cursorPosition;
                            selectionEnd = wordEnd;
                            hasSelection = true;
                        }
                        deleteSelection();
                    } else {
                        deleteForward();
                    }
                    break;
                    
                case KeyEvent.VK_ENTER:
                    insertText("\n");
                    break;
                    
                case KeyEvent.VK_TAB:
                    insertText("    "); // 4 spaces for tab
                    break;
                    
                case KeyEvent.VK_A:
                    if (ctrlPressed) {
                        selectAll();
                    }
                    break;
                    
                case KeyEvent.VK_C:
                    if (ctrlPressed) {
                        copy();
                    }
                    break;
                    
                case KeyEvent.VK_X:
                    if (ctrlPressed) {
                        cut();
                    }
                    break;
                    
                case KeyEvent.VK_V:
                    if (ctrlPressed) {
                        paste();
                    }
                    break;
            }
        }
        
        @Override
        public void keyTyped(KeyEvent e) {
            char c = e.getKeyChar();
            
            // Filter out control characters except for printable ones
            if (c >= 32 && c != 127 && !e.isControlDown()) {
                insertText(String.valueOf(c));
            }
        }
    }
    
    // Helper methods for word and line navigation
    private int findPreviousWordBoundary() {
        int pos = cursorPosition - 1;
        String textStr = text.toString();
        
        // Skip whitespace
        while (pos >= 0 && Character.isWhitespace(textStr.charAt(pos))) {
            pos--;
        }
        
        // Skip word characters
        while (pos >= 0 && !Character.isWhitespace(textStr.charAt(pos))) {
            pos--;
        }
        
        return Math.max(0, pos + 1);
    }
    
    private int findNextWordBoundary() {
        int pos = cursorPosition;
        String textStr = text.toString();
        
        // Skip current word
        while (pos < textStr.length() && !Character.isWhitespace(textStr.charAt(pos))) {
            pos++;
        }
        
        // Skip whitespace
        while (pos < textStr.length() && Character.isWhitespace(textStr.charAt(pos))) {
            pos++;
        }
        
        return Math.min(textStr.length(), pos);
    }
    
    private int findLineStart() {
        String textStr = text.toString();
        int pos = cursorPosition - 1;
        
        while (pos >= 0 && textStr.charAt(pos) != '\n') {
            pos--;
        }
        
        return pos + 1;
    }
    
    private int findLineEnd() {
        String textStr = text.toString();
        int pos = cursorPosition;
        
        while (pos < textStr.length() && textStr.charAt(pos) != '\n') {
            pos++;
        }
        
        return pos;
    }
    
    private void moveCursorVertical(int direction, boolean withSelection) {
        // This is a simplified vertical movement - could be enhanced
        int lineStart = findLineStart();
        int posInLine = cursorPosition - lineStart;
        
        if (direction < 0) {
            // Move up
            if (lineStart > 0) {
                int prevLineEnd = lineStart - 1;
                int prevLineStart = prevLineEnd;
                while (prevLineStart > 0 && text.charAt(prevLineStart - 1) != '\n') {
                    prevLineStart--;
                }
                int prevLineLength = prevLineEnd - prevLineStart;
                int newPos = prevLineStart + Math.min(posInLine, prevLineLength);
                
                if (withSelection) {
                    moveCursorWithSelection(newPos - cursorPosition);
                } else {
                    moveCursor(newPos - cursorPosition);
                }
            }
        } else {
            // Move down
            int lineEnd = findLineEnd();
            if (lineEnd < text.length()) {
                int nextLineStart = lineEnd + 1;
                int nextLineEnd = nextLineStart;
                while (nextLineEnd < text.length() && text.charAt(nextLineEnd) != '\n') {
                    nextLineEnd++;
                }
                int nextLineLength = nextLineEnd - nextLineStart;
                int newPos = nextLineStart + Math.min(posInLine, nextLineLength);
                
                if (withSelection) {
                    moveCursorWithSelection(newPos - cursorPosition);
                } else {
                    moveCursor(newPos - cursorPosition);
                }
            }
        }
    }
    
    // Helper classes
    private static class SyntaxRule {
        Pattern pattern;
        Color color;
        
        SyntaxRule(Pattern pattern, Color color) {
            this.pattern = pattern;
            this.color = color;
        }
    }
    
    private static class ColoredSegment {
        int start, end;
        Color color;
        
        ColoredSegment(int start, int end, Color color) {
            this.start = start;
            this.end = end;
            this.color = color;
        }
    }
}