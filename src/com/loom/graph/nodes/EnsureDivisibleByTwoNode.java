package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class EnsureDivisibleByTwoNode extends Node {
    {
        nodeDescription = "Converts inputNumber to an integer and adds one when it is odd, returning an even integer and an adjustment flag.";
    }

    
    public EnsureDivisibleByTwoNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Number.class, "inputNumber", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "outputNumber", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "wasAdjusted", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object inputValue = getAttribute("inputNumber").getValue();
        
        if (inputValue == null) {
            setError("Input number is null");
            return;
        }
        
        try {
            // Convert input to an integer
            int number;
            if (inputValue instanceof Number) {
                number = ((Number) inputValue).intValue();
            } else {
                number = Integer.parseInt(inputValue.toString());
            }
            
            boolean wasAdjusted = false;
            
            // Check if the number is odd
            if (number % 2 != 0) {
                // Make it even by adding 1
                number += 1;
                wasAdjusted = true;
            }
            
            // Set the output values
            getAttribute("outputNumber").setValue(number);
            getAttribute("wasAdjusted").setValue(wasAdjusted);
            getAttribute("error").setValue(null);
            
        } catch (NumberFormatException e) {
            setError("Invalid number format: " + e.getMessage());
        } catch (Exception e) {
            setError("Error processing number: " + e.getMessage());
        }
    }
    
    private void setError(String errorMessage) {
        getAttribute("outputNumber").setValue(null);
        getAttribute("wasAdjusted").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}