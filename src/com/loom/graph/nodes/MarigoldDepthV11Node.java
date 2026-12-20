package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.marigold.MarigoldSupport;

/** Marigold 1.1 depth for images and ordered video frames. */
public final class MarigoldDepthV11Node extends Node {
    {
        nodeDescription = "Estimates depth for images, Videos, or media files using local Marigold 1.1, with resolution, seed, denoising, ensembling, and temporal-reuse controls. Manages dependencies/models and returns depth images/video/files plus progress and status.";
    }

    private final MarigoldSupport runner = new MarigoldSupport(this, "1.1");

    public MarigoldDepthV11Node(Graph graph) {
        super(graph);
        runner.addAttributes();
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
