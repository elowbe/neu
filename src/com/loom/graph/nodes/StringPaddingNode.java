package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node that pads a string to a specific length with spaces.
 * Supports left, center, and right alignment.
 * 
 * Inputs:
 * - input: The string to pad (required)
 * - length: Target length for the string (required)
 * - alignment: Alignment type - "left", "center", or "right" (optional, default: "left")
 * 
 * Outputs:
 * - output: The padded string
 */
public class StringPaddingNode extends Node {
    {
        nodeDescription = "Pads text with spaces to the requested length using left, center, or right alignment; truncates excess characters and treats negative lengths as zero.";
    }

    
    public StringPaddingNode(Graph graph) {
        super(graph);
        
        // Input: String to pad
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        
        // Input: Target length
        addAttribute(new Attribute(this, Integer.class, "length", IOState.INPUT, true));
        
        // Input: Alignment type (left, center, right)
        addAttribute(new Attribute(this, String.class, "alignment", IOState.INPUT, false));
        
        // Output: Padded string
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            // Get input string
            Object inputValue = getAttribute("input").getValue();
            String input = inputValue != null ? inputValue.toString() : "";
            
            // Get target length
            Object lengthValue = getAttribute("length").getValue();
            int targetLength;
            if (lengthValue instanceof Number) {
                targetLength = ((Number) lengthValue).intValue();
            } else if (lengthValue != null) {
                try {
                    targetLength = Integer.parseInt(lengthValue.toString());
                } catch (NumberFormatException e) {
                    getAttribute("output").setValue(input);
                    return;
                }
            } else {
                getAttribute("output").setValue(input);
                return;
            }
            
            // Ensure target length is non-negative
            if (targetLength < 0) {
                targetLength = 0;
            }
            
            // Get alignment (default to "left")
            Object alignmentValue = getAttribute("alignment").getValue();
            String alignment = "left";
            if (alignmentValue != null) {
                alignment = alignmentValue.toString().trim().toLowerCase();
            }
            
            // Calculate current length
            int currentLength = input.length();
            String result;
            
            if (currentLength >= targetLength) {
                // Truncate if longer than target length
                if (currentLength > targetLength) {
                    input = input.substring(0, targetLength);
                }
                result = input;
            } else {
                // Calculate padding needed
                int paddingNeeded = targetLength - currentLength;
                
                // Apply padding based on alignment
                switch (alignment) {
                    case "center":
                    case "centre":
                        int leftPadding = paddingNeeded / 2;
                        int rightPadding = paddingNeeded - leftPadding;
                        result = repeat(' ', leftPadding) + input + repeat(' ', rightPadding);
                        break;
                        
                    case "right":
                        result = repeat(' ', paddingNeeded) + input;
                        break;
                        
                    case "left":
                    default:
                        result = input + repeat(' ', paddingNeeded);
                        break;
                }
            }
            
            getAttribute("output").setValue(result);
            
        } catch (Exception e) {
            getAttribute("output").setValue(null);
            e.printStackTrace();
        }
    }
    
    /**
     * Helper method to repeat a character n times
     */
    private String repeat(char c, int count) {
        if (count <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append(c);
        }
        return sb.toString();
    }
}

