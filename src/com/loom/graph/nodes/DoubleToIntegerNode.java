package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "truncate", "to integer", "int", "floor" })
public class DoubleToIntegerNode extends Node {
    {
        nodeDescription = "Converts a Double to an Integer using Number.intValue, truncating fractional digits toward zero; reports missing or invalid input.";
    }

    public DoubleToIntegerNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "inputDouble", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "outputInteger", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Double inputValue = (Double) getAttribute("inputDouble").getValue();
        
        if (inputValue == null) {
            getAttribute("outputInteger").setValue(null);
            getAttribute("error").setValue("Input value is null");
            return;
        }

        try {
            int result = inputValue.intValue();
            getAttribute("outputInteger").setValue(result);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("outputInteger").setValue(null);
            getAttribute("error").setValue("Error converting double to integer: " + e.getMessage());
        }
    }
}