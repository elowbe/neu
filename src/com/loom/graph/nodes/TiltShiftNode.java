package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;

public class TiltShiftNode extends Node {
    {
        nodeDescription = "Creates a miniature/tilt-shift effect by blending a box-blurred image with the original according to a horizontal focus band defined by normalized focusCenter and focusWidth.";
    }

	public TiltShiftNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Float.class, "focusCenter", IOState.INPUT, true));
		addAttribute(new Attribute(this, Float.class, "focusWidth", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "blurStrength", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Float focusCenter = getAttributeValueAs("focusCenter", Float.class);
		Float focusWidth = getAttributeValueAs("focusWidth", Float.class);
		Integer blurStrength = getAttributeValueAs("blurStrength", Integer.class);

		if (inputImage == null || focusCenter == null || focusWidth == null || blurStrength == null) {
			getAttribute("outputImage").setValue(null);
			return;
		}

		int width = inputImage.getWidth();
		int height = inputImage.getHeight();

		BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

		// Create blur kernel
		int kernelSize = blurStrength * 2 + 1;
		float[] kernelData = new float[kernelSize * kernelSize];
		float kernelValue = 1.0f / (kernelSize * kernelSize);
		for (int i = 0; i < kernelData.length; i++) {
			kernelData[i] = kernelValue;
		}
		Kernel kernel = new Kernel(kernelSize, kernelSize, kernelData);
		ConvolveOp blurOp = new ConvolveOp(kernel, ConvolveOp.EDGE_NO_OP, null);

		// Apply tilt-shift effect
		BufferedImage blurredImage = blurOp.filter(inputImage, null);
		int focusCenterPixel = (int) (focusCenter * height);
		int focusWidthPixels = (int) (focusWidth * height);

		for (int y = 0; y < height; y++) {
			float blendFactor = calculateBlendFactor(y, focusCenterPixel, focusWidthPixels, height);
			for (int x = 0; x < width; x++) {
				int originalRGB = inputImage.getRGB(x, y);
				int blurredRGB = blurredImage.getRGB(x, y);
				int blendedRGB = blendColors(originalRGB, blurredRGB, blendFactor);
				outputImage.setRGB(x, y, blendedRGB);
			}
		}

		getAttribute("outputImage").setValue(outputImage);
	}

	private float calculateBlendFactor(int y, int focusCenter, int focusWidth, int height) {
		int halfFocusWidth = focusWidth / 2;
		if (y < focusCenter - halfFocusWidth) {
			return Math.min(1.0f, (float)(focusCenter - halfFocusWidth - y) / (height / 4));
		} else if (y > focusCenter + halfFocusWidth) {
			return Math.min(1.0f, (float)(y - (focusCenter + halfFocusWidth)) / (height / 4));
		}
		return 0.0f;
	}

	private int blendColors(int color1, int color2, float factor) {
		int r1 = (color1 >> 16) & 0xff;
		int g1 = (color1 >> 8) & 0xff;
		int b1 = color1 & 0xff;
		int r2 = (color2 >> 16) & 0xff;
		int g2 = (color2 >> 8) & 0xff;
		int b2 = color2 & 0xff;
		int r = (int) (r1 + factor * (r2 - r1));
		int g = (int) (g1 + factor * (g2 - g1));
		int b = (int) (b1 + factor * (b2 - b1));
		return (0xff << 24) | (r << 16) | (g << 8) | b;
	}
}