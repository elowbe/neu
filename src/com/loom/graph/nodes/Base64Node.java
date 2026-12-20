package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class Base64Node extends Node {
    {
        nodeDescription = "Encodes a BufferedImage as PNG bytes and returns the Base64 string without a data-URL prefix.";
    }

    public Base64Node(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, java.awt.image.BufferedImage.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
    }

    public void execute() {
        BufferedImage input = (BufferedImage) getAttribute("input").getValue();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
			ImageIO.write(input, "png", bos);
		} catch (IOException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
        byte[] bArray = bos.toByteArray();
        String base64String = Base64.getEncoder().encodeToString(bArray);
        getAttribute("output").setValue(base64String);
    }
}