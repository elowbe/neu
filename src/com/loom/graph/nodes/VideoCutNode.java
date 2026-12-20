package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoCutNode extends Node {
    {
        nodeDescription = "Extracts a zero-based inclusive startFrame/endFrame range through VideoEditor.cut, clipping endFrame to the source's last frame, and returns a Video with corresponding audio and duration.";
    }

	public VideoCutNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "startFrame", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "endFrame", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
		Number startFrame = getAttributeValueAs("startFrame", Number.class);
		Number endFrame = getAttributeValueAs("endFrame", Number.class);

		if (inputVideo == null || startFrame == null || endFrame == null) {
			setError("Input video or frame range is null");
			return;
		}

		try {
			Video result = VideoEditor.cut(inputVideo, startFrame.intValue(), endFrame.intValue());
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