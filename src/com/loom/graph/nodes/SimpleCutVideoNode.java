package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Cuts a {@link Video} by removing all frames before a given frame index.
 * <p>
 * This operates on the in-memory {@link Video} object (frames list) and is exact
 * by frame index.
 */
public class SimpleCutVideoNode extends Node {
    {
        nodeDescription = "Clones a Video and trims frameCount frames from its beginning, keeping the remaining frames through the original last frame; rejects removing all frames.";
    }

	public SimpleCutVideoNode(Graph graph) {
		super(graph);
		category = "video";

		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		// Number of frames to remove from the beginning (0 keeps the video unchanged)
		addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.INPUT, true));

		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
		Integer frameCountToCut = getAttributeValueAs("frameCount", Integer.class);

		if (inputVideo == null) {
			setError("Input video must be provided");
			return;
		}
		if (inputVideo.getFrames() == null || inputVideo.getFrames().isEmpty()) {
			setError("Input video has no frames");
			return;
		}
		if (frameCountToCut == null) {
			setError("Frame count must be provided");
			return;
		}
		if (frameCountToCut < 0) {
			setError("Frame count must be >= 0");
			return;
		}

		int frameCount = inputVideo.getFrames().size();
		if (frameCountToCut >= frameCount) {
			setError("Frame count to cut (" + frameCountToCut + ") must be < frame count (" + frameCount + ")");
			return;
		}

		try {
			Video result = inputVideo.clone();
			result.trimVideo(frameCountToCut, frameCount - 1);
			getAttribute("outputVideo").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error cutting video: " + e.getMessage());
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputVideo").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}

