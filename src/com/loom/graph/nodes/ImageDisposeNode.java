package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Disposes a BufferedImage by invoking flush() to release any system resources
 * associated with it. Returns a success flag and basic metadata about the
 * disposed image.
 */
public class ImageDisposeNode extends Node {
    {
        nodeDescription = "Flushes a BufferedImage's cached resources and returns its dimensions, disposed flag, and a width*height*4 byte estimate. Does not guarantee immediate heap reclamation.";
    }


    public ImageDisposeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "disposed", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "estimatedFreedBytes", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage input = getAttributeValueAs("inputImage", BufferedImage.class);

        if (input == null) {
            setError("Input image is required");
            return;
        }

        try {
            int w = input.getWidth();
            int h = input.getHeight();
            // Very rough estimate: assume 4 bytes per pixel (ARGB)
            long estimated = (long) w * (long) h * 4L;

            input.flush();

            setAttributeValue("disposed", Boolean.TRUE);
            setAttributeValue("width", w);
            setAttributeValue("height", h);
            setAttributeValue("estimatedFreedBytes", estimated);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error disposing image: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("disposed", Boolean.FALSE);
        setAttributeValue("width", null);
        setAttributeValue("height", null);
        setAttributeValue("estimatedFreedBytes", null);
        setAttributeValue("error", message);
    }
}


