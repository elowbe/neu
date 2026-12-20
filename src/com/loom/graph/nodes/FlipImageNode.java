package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

public class FlipImageNode extends Node {
    {
        nodeDescription = "Mirrors an image horizontally when horizontal=true or vertically when false and returns a new ARGB image.";
    }


	public FlipImageNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "horizontal", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
			Object horizontalValue = getAttribute("horizontal").getValue();
			Boolean flipHorizontal = horizontalValue == null ? null : Boolean.valueOf(String.valueOf(horizontalValue));

			if (inputImage == null || flipHorizontal == null) {
				setError("Input image or horizontal flag is null");
				return;
			}

			BufferedImage outputImage = flipImage(inputImage, flipHorizontal);
			getAttribute("outputImage").setValue(outputImage);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			e.printStackTrace();
			setError("Error flipping image: " + e.getMessage());
		}
	}

	private BufferedImage flipImage(BufferedImage input, boolean horizontal) {
		int width = input.getWidth();
		int height = input.getHeight();

		BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2d = output.createGraphics();
		AffineTransform transform = new AffineTransform();

		if (horizontal) {
			// Mirror across vertical axis: scale X by -1 then translate to align
			transform.scale(-1, 1);
			transform.translate(-width, 0);
		} else {
			// Mirror across horizontal axis: scale Y by -1 then translate
			transform.scale(1, -1);
			transform.translate(0, -height);
		}

		g2d.drawImage(input, transform, null);
		g2d.dispose();
		return output;
	}

	private void setError(String message) {
		getAttribute("outputImage").setValue(null);
		getAttribute("error").setValue(message);
	}
}


