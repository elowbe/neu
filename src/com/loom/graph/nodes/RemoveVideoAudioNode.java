package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Removes audio from an in-memory {@link Video} while leaving the input video
 * unchanged.
 */
public class RemoveVideoAudioNode extends Node {
    {
        nodeDescription = "Clones the input Video, removes its audio track, and returns the silent clone.";
    }

	public RemoveVideoAudioNode(Graph graph) {
		super(graph);
		category = "video";

		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);

		if (inputVideo == null) {
			setError("Input video must be provided");
			return;
		}
		if (inputVideo.getFrames() == null || inputVideo.getFrames().isEmpty()) {
			setError("Input video has no frames");
			return;
		}

		try {
			Video result = inputVideo.clone();
			result.removeAudio();
			getAttribute("outputVideo").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error removing video audio: " + e.getMessage());
		}
	}

	private void setError(String errorMessage) {
		getAttribute("outputVideo").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
