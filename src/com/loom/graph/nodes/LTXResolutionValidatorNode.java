package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class LTXResolutionValidatorNode extends Node {
    {
        nodeDescription = "Rounds width and height to the nearest multiples of 32 for LTX video generation; rejects rounded dimensions smaller than 32.";
    }

    public LTXResolutionValidatorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "inputWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "inputHeight", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "validWidth", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "validHeight", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Double inputWidth = ((Number)getAttributeValueAs("inputWidth", Number.class)).doubleValue();
        Double inputHeight = ((Number)getAttributeValueAs("inputHeight", Number.class)).doubleValue();
        
        if (inputWidth == null || inputHeight == null) {
            setNullOutputs("Input dimensions cannot be null");
            return;
        }

        // Convert to integers and round to nearest multiple of 32
        int validWidth = Math.round(inputWidth.floatValue() / 32f) * 32;
        int validHeight = Math.round(inputHeight.floatValue() / 32f) * 32;

        // Verify minimum dimensions
        if (validWidth < 32 || validHeight < 32) {
            setNullOutputs("Dimensions too small, minimum is 32x32");
            return;
        }

        setAttributeValue("validWidth", validWidth);
        setAttributeValue("validHeight", validHeight);
        setAttributeValue("error", null);
    }

    private void setNullOutputs(String error) {
        setAttributeValue("validWidth", null);
        setAttributeValue("validHeight", null);
        setAttributeValue("error", error);
    }
}