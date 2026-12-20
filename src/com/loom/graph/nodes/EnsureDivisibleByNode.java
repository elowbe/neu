package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class EnsureDivisibleByNode extends Node {
    {
        nodeDescription = "Converts inputNumber to an integer and rounds it upward to the next multiple of the absolute nonzero divisor; returns the adjusted integer and whether it changed.";
    }


    public EnsureDivisibleByNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Number.class, "inputNumber", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "divisor", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "outputNumber", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "wasAdjusted", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));

        // Provide a sensible default divisor of 2 (even) while still allowing override via input
        getAttribute("divisor").setValue(2);
    }

    @Override
    public void execute() {
        Object inputValue = getAttribute("inputNumber").getValue();
        Object divisorValue = getAttribute("divisor").getValue();

        if (inputValue == null) {
            setError("Input number is null");
            return;
        }

        if (divisorValue == null) {
            setError("Divisor is null");
            return;
        }

        try {
            int number;
            if (inputValue instanceof Number) {
                number = ((Number) inputValue).intValue();
            } else {
                number = Integer.parseInt(inputValue.toString());
            }

            int divisor;
            if (divisorValue instanceof Number) {
                divisor = ((Number) divisorValue).intValue();
            } else {
                divisor = Integer.parseInt(divisorValue.toString());
            }

            if (divisor == 0) {
                setError("Divisor cannot be zero");
                return;
            }

            // Normalize divisor to positive
            divisor = Math.abs(divisor);

            boolean wasAdjusted = false;

            int remainder = Math.floorMod(number, divisor);
            if (remainder != 0) {
                int delta = divisor - remainder; // always in [1, divisor-1]
                number += delta; // adjust upward to next multiple
                wasAdjusted = true;
            }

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


