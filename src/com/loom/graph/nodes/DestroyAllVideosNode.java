package com.loom.graph.nodes;

import java.util.HashSet;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/**
 * Disposes every {@link Video} tracked by the graph and clears {@link Video}
 * values held on node attributes (outputs and unconnected inputs).
 */
public class DestroyAllVideosNode extends Node {
    {
        nodeDescription = "Finds Video objects owned by or stored in the graph, asynchronously disposes them, clears graph ownership, and clears video-valued unconnected terminals to release resources.";
    }


	public DestroyAllVideosNode(Graph graph) {
		super(graph);
	}

	@Override
	public void execute() {
		Graph g = getGraph();
		HashSet<Video> videos = new HashSet<>();
		videos.addAll(g.createdVideos);
		for (Node n : g.getNodeList()) {
			for (Attribute a : n.getAttributes()) {
				if (a.isInput() && a.getConnected() != null) {
					continue;
				}
				Object v = a.getValue();
				if (v instanceof Video) {
					videos.add((Video) v);
				}
			}
		}
		g.createdVideos.clear();
		for (Video video : videos) {
			if (video == null || video.isDisposed()) {
				continue;
			}
			video.ownerGraph = null;
			new Thread(() -> video.dispose()).start();
		}
		for (Node n : g.getNodeList()) {
			for (Attribute a : n.getAttributes()) {
				if (a.isInput() && a.getConnected() != null) {
					continue;
				}
				if (a.getValue() instanceof Video) {
					a.setValue(null);
				}
			}
		}
	}
}
