package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.marigold.MarigoldSupport;

/** Official Marigold V2 Log-stage2 depth backend (Linux/CUDA). */
public final class MarigoldDepthV2Node extends Node {
    {
        nodeDescription = "Estimates depth for images, Videos, or media files using local Marigold 2, with resolution, seed, FPS, and memory/chunk controls. Manages dependencies/models and returns depth images/video/files plus processed-frame count and status.";
    }

    private final MarigoldSupport runner = new MarigoldSupport(this, "2");

    public MarigoldDepthV2Node(Graph graph) {
        super(graph);
        runner.addAttributes();
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
