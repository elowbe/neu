package com.loom.graph.nodes;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VerticalCenterStripMaskNode extends Node {
    {
        nodeDescription = "Keeps only a centered vertical strip of an image and makes the rest transparent, or clears that strip when inverse=true. Width at most one is a fraction of image width; larger values are pixels.";
    }


	public VerticalCenterStripMaskNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "width", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "inverse", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Double widthValue = getAttributeValueAs("width", Double.class);
		Boolean inverse = getAttributeValueAs("inverse", Boolean.class);

		if (inputImage == null) {
			setError("Input image is required");
			return;
		}
		if (widthValue == null) {
			setError("Width is required");
			return;
		}
		if (inverse == null) {
			setError("Inverse flag is required");
			return;
		}

		try {
			int imgWidth = inputImage.getWidth();
			int imgHeight = inputImage.getHeight();

			if (widthValue <= 0) {
				setError("Width must be positive");
				return;
			}

			int stripWidth;
			if (widthValue <= 1.0) {
				stripWidth = (int) Math.round(widthValue * imgWidth);
			} else {
				stripWidth = (int) Math.round(widthValue);
			}
			if (stripWidth < 1) {
				stripWidth = 1;
			}
			if (stripWidth > imgWidth) {
				stripWidth = imgWidth;
			}

			int x = (imgWidth - stripWidth) / 2;

			BufferedImage outputImage = new BufferedImage(imgWidth, imgHeight, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g2d = outputImage.createGraphics();

			if (inverse) {
				// Start with the original image and clear the centered strip to transparent
				g2d.drawImage(inputImage, 0, 0, null);
				g2d.setComposite(AlphaComposite.Clear);
				g2d.fillRect(x, 0, stripWidth, imgHeight);
			} else {
				// Keep-only mode: draw only the centered strip from the source
				g2d.drawImage(
					inputImage,
					x, 0, x + stripWidth, imgHeight,
					x, 0, x + stripWidth, imgHeight,
					null
				);
			}

			g2d.dispose();

			setAttributeValue("outputImage", outputImage);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error masking vertical strip: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}



