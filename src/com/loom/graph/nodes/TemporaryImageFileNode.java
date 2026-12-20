package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

public class TemporaryImageFileNode extends Node {
    {
        nodeDescription = "Writes an input image to a graph-managed temporary image file and returns its File object.";
    }

	public TemporaryImageFileNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, File.class, "outputFile", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();

		if (inputImage == null) {
			getAttribute("outputFile").setValue(null);
			getAttribute("error").setValue("Input image is null");
			return;
		}

		File tempFile = getGraph().createTempImageFile(inputImage);
		getAttribute("outputFile").setValue(tempFile);
		getAttribute("error").setValue(null);

	}
}