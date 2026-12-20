package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.Arrays;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DestroyVideoNode extends Node {
    {
        nodeDescription = "Asynchronously disposes the supplied Video and removes it from the graph's created-video registry.";
    }

	public DestroyVideoNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "video", IOState.INPUT, true));
	}

	@Override
	public void execute() {
		Video video = getAttributeValueAs("video", Video.class);
		if (video != null) {
			new Thread(() -> {video.dispose(); getGraph().createdVideos.remove(video);}).start();
		}
		
	}
}