package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

public class ScaleImageNode extends Node {
    {
        nodeDescription = "Scales both image dimensions by scaleFactor using nearest-neighbor interpolation and returns a new ARGB image.";
    }


	public ScaleImageNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "scaleFactor", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
			Double scaleFactor = Double.valueOf(getAttribute("scaleFactor").getValue().toString());
			if (inputImage == null || scaleFactor == null) {
				setError("One or more required inputs are null");
				return;
			}

			if (scaleFactor <= 0) {
				setError("Scale factor must be greater than 0");
				return;
			}

			BufferedImage outputImage = scaleImage(inputImage, scaleFactor);
			getAttribute("outputImage").setValue(outputImage);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			e.printStackTrace();
			setError("Error scaling image: " + e.getMessage());
		}
	}

	private BufferedImage scaleImage(BufferedImage inputImage, double scaleFactor) {
		int sourceWidth = inputImage.getWidth();
		int sourceHeight = inputImage.getHeight();

		int targetWidth = (int) Math.round(sourceWidth * scaleFactor);
		int targetHeight = (int) Math.round(sourceHeight * scaleFactor);

		BufferedImage outputImage = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2d = outputImage.createGraphics();

		g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		g2d.drawImage(inputImage, 0, 0, targetWidth, targetHeight, null);
		g2d.dispose();

		return outputImage;
	}

	private void setError(String errorMessage) {
		getAttribute("outputImage").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}