package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Trims an in-memory {@link Video} by removing a number of frames from the
 * beginning and end.
 */
public class TrimVideoNode extends Node {
    {
        nodeDescription = "Clones a Video and removes startTrim frames from its beginning and endTrim frames from its end, recalculating duration; rejects trims that remove every frame.";
    }

	public TrimVideoNode(Graph graph) {
		super(graph);
		category = "video";

		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "startTrim", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "endTrim", IOState.INPUT, true));

		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
		Integer startTrim = getAttributeValueAs("startTrim", Integer.class);
		Integer endTrim = getAttributeValueAs("endTrim", Integer.class);

		if (inputVideo == null) {
			setError("Input video must be provided");
			return;
		}
		if (inputVideo.getFrames() == null || inputVideo.getFrames().isEmpty()) {
			setError("Input video has no frames");
			return;
		}
		if (startTrim == null) {
			setError("Start trim must be provided");
			return;
		}
		if (endTrim == null) {
			setError("End trim must be provided");
			return;
		}
		if (startTrim < 0) {
			setError("Start trim must be >= 0");
			return;
		}
		if (endTrim < 0) {
			setError("End trim must be >= 0");
			return;
		}

		int frameCount = inputVideo.getFrames().size();
		int startFrame = startTrim;
		int endFrame = frameCount - endTrim - 1;
		if (startFrame > endFrame) {
			setError("Trim values remove all frames from the input video");
			return;
		}

		try {
			Video result = inputVideo.clone();
			result.trimVideo(startFrame, endFrame);
			result.syncDurationFromFrames();
			getAttribute("outputVideo").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error trimming video: " + e.getMessage());
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputVideo").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
