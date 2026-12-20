package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.Arrays;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoBufferNode extends Node {
    {
        nodeDescription = "Accumulates incoming Video segments across executions by stitching each onto an internal buffer; outputs the combined Video and disposes/clears the buffer on graph reset.";
    }

	Video buffer;

	public VideoBufferNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "new-part", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
	}

	@Override
	public void onGraphReset() {
		// TODO Auto-generated method stub
		super.onGraphReset();
		if (buffer != null) {
			buffer.dispose();
		}
		buffer = null;
	}

	@Override
	public void execute() {
		Video newPart = getAttributeValueAs("new-part", Video.class);
		if (newPart != null) {
			if (buffer == null) {
				buffer = newPart.clone();
			} else {
				ArrayList<Video> vids = new ArrayList<Video>();
				vids.add(buffer);
				vids.add(newPart);
				buffer = VideoEditor.stitch(vids);
			}
		}
		setAttributeValue("outputVideo", buffer);
	}

	private void setError(String errorMessage) {
		getAttribute("outputVideo").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}