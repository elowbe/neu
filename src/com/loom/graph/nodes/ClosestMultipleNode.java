package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "round", "round to nearest", "snap" })
public class ClosestMultipleNode extends Node {
    {
        nodeDescription = "Rounds value/multiple to the nearest integer and multiplies back to return the closest multiple; rejects a zero multiple.";
    }

    public ClosestMultipleNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "multiple", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "result", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Double value = getAttributeValueAs("value", Double.class);
        Double multiple = getAttributeValueAs("multiple", Double.class);
        
        if (value == null || multiple == null) {
            setError("Input value and multiple cannot be null");
            return;
        }

        if (multiple == 0) {
            setError("Multiple cannot be zero");
            return;
        }

        try {
            double result = Math.round(value / multiple) * multiple;
            setAttributeValue("result", result);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error calculating closest multiple: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("result", null);
        setAttributeValue("error", message);
    }
}