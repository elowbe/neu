package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.awt.Graphics2D;
import java.awt.Color;

public class EmptyImageNode extends Node {
    {
        nodeDescription = "Creates an opaque black square ARGB image whose width and height equal the positive size input.";
    }

    public EmptyImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Integer.class, "size", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Integer size = getAttributeValueAs("size", Integer.class);
        
        if (size == null) {
            setError("Size input is null");
            return;
        }
        
        if (size <= 0) {
            setError("Size must be greater than 0");
            return;
        }

        try {
            BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = image.createGraphics();
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, 0, size, size);
            g2d.dispose();
            
            setAttributeValue("outputImage", image);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error creating image: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}