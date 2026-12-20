package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageToVideoFrameCountNode extends Node {
    {
        nodeDescription = "Creates a silent Video by repeating copies of one image for frameCount frames at frameRate, with duration equal to frameCount/frameRate.";
    }

	public ImageToVideoFrameCountNode(Graph graph) {
		super(graph);
		category = "video";

		// Input attributes
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.INPUT, true));

		// Output attributes
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Float frameRate = getAttributeValueAs("frameRate", Float.class);
		Integer frameCount = getAttributeValueAs("frameCount", Integer.class);

		if (inputImage == null) {
			setError("Input image must be provided");
			return;
		}
		if (frameRate == null || frameRate <= 0) {
			setError("Frame rate must be positive");
			return;
		}
		if (frameCount == null || frameCount <= 0) {
			setError("Frame count must be positive");
			return;
		}

		try {
			List<BufferedImage> frames = new ArrayList<>(frameCount);
			for (int i = 0; i < frameCount; i++) {
				frames.add(copyImage(inputImage));
			}

			double duration = frameCount / (double) frameRate;
			Video result = new Video(frames, null, frameRate, null, inputImage.getWidth(), inputImage.getHeight(),
					duration);

			getAttribute("outputVideo").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error creating video: " + e.getMessage());
		}
	}

	private BufferedImage copyImage(BufferedImage source) {
		int imageType = source.getType() == BufferedImage.TYPE_CUSTOM ? BufferedImage.TYPE_INT_ARGB : source.getType();
		BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), imageType);
		Graphics2D graphics = copy.createGraphics();
		try {
			graphics.drawImage(source, 0, 0, null);
		} finally {
			graphics.dispose();
		}
		return copy;
	}

	private void setError(String errorMessage) {
		getAttribute("outputVideo").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
