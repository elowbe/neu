package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;

public class SharpenImageNode extends Node {
    {
        nodeDescription = "Sharpens an image with a fixed 3x3 convolution kernel whose center is 5 and four adjacent weights are -1; leaves border pixels unchanged.";
    }

    public SharpenImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        try {
            float[] sharpenMatrix = {
                0.0f, -1.0f, 0.0f,
                -1.0f, 5.0f, -1.0f,
                0.0f, -1.0f, 0.0f
            };

            Kernel kernel = new Kernel(3, 3, sharpenMatrix);
            ConvolveOp convolveOp = new ConvolveOp(kernel, ConvolveOp.EDGE_NO_OP, null);
            BufferedImage outputImage = convolveOp.filter(inputImage, null);

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error sharpening image: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}