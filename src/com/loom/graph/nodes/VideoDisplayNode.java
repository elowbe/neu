package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.VideoCapture;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoDisplayNode extends Node {
    {
        nodeDescription = "Passes the input Video to a configured VideoCapture callback for display; the default callback does nothing until the host installs one.";
    }

	public static VideoCapture capture = (video) ->{
		
	};
	public VideoDisplayNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "video", IOState.INPUT, true));
	}

	public void execute() {
		try {
			Video input = getAttributeValueAs("video", Video.class);
			if(capture != null) {
				capture.capture(input);
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}