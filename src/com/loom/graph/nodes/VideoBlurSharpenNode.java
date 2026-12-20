package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.util.ArrayList;
import java.util.List;

public class VideoBlurSharpenNode extends Node {
    {
        nodeDescription = "Applies a 3x3 convolution to every video frame: negative intensity blurs and nonnegative intensity sharpens. Returns a Video preserving source audio and timing.";
    }

	public VideoBlurSharpenNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Float.class, "intensity", IOState.INPUT, true)); // -1.0 to 1.0, negative for
																							// blur, positive for
																							// sharpen
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
		Number intensity = getAttributeValueAs("intensity", Number.class);

		if (inputVideo == null || intensity == null) {
			setError("Input values cannot be null");
			return;
		}

		try {
			List<BufferedImage> processedFrames = new ArrayList<>();
			float[] kernel;

			if (intensity.floatValue() < 0) {
				// Blur kernel
				float blurIntensity = -intensity.floatValue();
				kernel = new float[] { blurIntensity / 16, blurIntensity / 8, blurIntensity / 16, blurIntensity / 8,
						1 - blurIntensity, blurIntensity / 8, blurIntensity / 16, blurIntensity / 8,
						blurIntensity / 16 };
			} else {
				// Sharpen kernel
				kernel = new float[] { -intensity.floatValue() / 8, -intensity.floatValue() / 8,
						-intensity.floatValue() / 8, -intensity.floatValue() / 8, 1 + intensity.floatValue(),
						-intensity.floatValue() / 8, -intensity.floatValue() / 8, -intensity.floatValue() / 8,
						-intensity.floatValue() / 8 };
			}

			ConvolveOp convolveOp = new ConvolveOp(new Kernel(3, 3, kernel));

			for (BufferedImage frame : inputVideo.getFrames()) {
				BufferedImage processedFrame = new BufferedImage(frame.getWidth(), frame.getHeight(),
						BufferedImage.TYPE_INT_ARGB);
				convolveOp.filter(frame, processedFrame);
				processedFrames.add(processedFrame);
			}

			Video outputVideo = new Video(processedFrames, inputVideo.getAudioData(), inputVideo.getFrameRate(),
					inputVideo.getAudioFormat(), inputVideo.getWidth(), inputVideo.getHeight(),
					inputVideo.getDuration());

			setAttributeValue("outputVideo", outputVideo);
			setAttributeValue("error", null);

		} catch (Exception e) {
			setError("Error processing video: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputVideo", null);
		setAttributeValue("error", message);
	}
}