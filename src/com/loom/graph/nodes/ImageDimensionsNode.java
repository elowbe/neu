package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.awt.image.BufferedImage;

public class ImageDimensionsNode extends Node {
    {
        nodeDescription = "Returns the input image's width and height in pixels; clears both outputs for a missing image.";
    }

    public ImageDimensionsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage image = (BufferedImage) getAttribute("inputImage").getValue();
        
        if (image != null) {
            getAttribute("width").setValue(image.getWidth());
            getAttribute("height").setValue(image.getHeight());
        } else {
            getAttribute("width").setValue(null);
            getAttribute("height").setValue(null);
        }
    }
}