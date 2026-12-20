package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;

public class ContrastAdjustmentNode extends Node {
    {
        nodeDescription = "Applies a zero-offset RescaleOp multiplying image channel values by contrastFactor. This scales channel intensity rather than adjusting contrast around a midpoint.";
    }

    public ContrastAdjustmentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "contrastFactor", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        double contrastFactor = Double.valueOf(getAttribute("contrastFactor").getValue().toString());

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        try {
            RescaleOp rescaleOp = new RescaleOp((float) contrastFactor, 0, null);
            BufferedImage outputImage = rescaleOp.filter(inputImage, null);

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error adjusting contrast: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}