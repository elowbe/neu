package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SetVideoFrameRate extends Node {
    {
        nodeDescription = "Clones a Video and changes its frameRate field without resampling frames or explicitly recalculating duration; returns the clone.";
    }

	public SetVideoFrameRate(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "newFrameRate", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
		Integer startFrame = getAttributeValueAs("newFrameRate", Integer.class);

		Video clone = inputVideo.clone();
		clone.frameRate = (startFrame);
		setAttribute("outputVideo", clone);
	}

}