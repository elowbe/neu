package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Sets the nominal frame rate on an in-memory {@link Video} without adding or
 * dropping frames (same as {@link ChangeVideoFrameRateNode}'s stream-copy style
 * timing change, but for {@link Video} objects).
 */
public class ChangeVideoObjectFrameRateNode extends Node {
    {
        nodeDescription = "Clones a Video, sets its playback frame rate, and recomputes duration from its unchanged frames; changing frame rate therefore changes playback speed and duration.";
    }


	public ChangeVideoObjectFrameRateNode(Graph graph) {
		super(graph);
		category = "video";

		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));

		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
		Float frameRate = getAttributeValueAs("frameRate", Float.class);

		if (inputVideo == null) {
			setError("Input video must be provided");
			return;
		}
		if (inputVideo.getFrames() == null || inputVideo.getFrames().isEmpty()) {
			setError("Input video has no frames");
			return;
		}
		if (frameRate == null || frameRate <= 0) {
			setError("Frame rate must be positive");
			return;
		}

		try {
			Video result = inputVideo.clone();
			result.frameRate = frameRate;
			result.syncDurationFromFrames();
			getAttribute("outputVideo").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error changing frame rate: " + e.getMessage());
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputVideo").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
