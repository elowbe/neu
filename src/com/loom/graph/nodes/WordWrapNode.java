package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class WordWrapNode extends BaseStringOperationNode {
    {
        nodeDescription = "Wraps text to the requested character width, preserves existing line breaks, prefers word boundaries, and splits individual words longer than the width. Nonpositive widths pass through unchanged.";
    }

    public WordWrapNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Object textObj = getAttribute("text").getValue();
        Object widthObj = getAttribute("width").getValue();
        
        if (textObj == null || widthObj == null) {
            setOutput(null);
            return;
        }
        
        String text = textObj.toString();
        int width;
        
        try {
            if (widthObj instanceof Integer) {
                width = (Integer) widthObj;
            } else {
                width = Integer.parseInt(widthObj.toString());
            }
        } catch (NumberFormatException e) {
            setOutput(null);
            return;
        }
        
        if (width <= 0) {
            setOutput(text);
            return;
        }
        
        setOutput(wrapText(text, width));
    }
    
    private String wrapText(String text, int width) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        
        StringBuilder result = new StringBuilder();
        String[] lines = text.split("\n");
        
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                result.append("\n");
            }
            result.append(wrapLine(lines[i], width));
        }
        
        return result.toString();
    }
    
    private String wrapLine(String line, int width) {
        if (line.length() <= width) {
            return line;
        }
        
        StringBuilder result = new StringBuilder();
        String[] words = line.split(" ");
        StringBuilder currentLine = new StringBuilder();
        
        for (String word : words) {
            // If adding this word would exceed the width
            if (currentLine.length() + word.length() + 1 > width && currentLine.length() > 0) {
                result.append(currentLine.toString()).append("\n");
                currentLine = new StringBuilder();
            }
            
            // If the word itself is longer than the width, break it
            if (word.length() > width) {
                if (currentLine.length() > 0) {
                    result.append(currentLine.toString()).append("\n");
                    currentLine = new StringBuilder();
                }
                
                while (word.length() > width) {
                    result.append(word.substring(0, width)).append("\n");
                    word = word.substring(width);
                }
                
                if (word.length() > 0) {
                    currentLine.append(word);
                }
            } else {
                if (currentLine.length() > 0) {
                    currentLine.append(" ");
                }
                currentLine.append(word);
            }
        }
        
        if (currentLine.length() > 0) {
            result.append(currentLine.toString());
        }
        
        return result.toString();
    }
}