package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.LFM3Support;

/** Local Liquid AI LFM3-VL-2B image and video understanding, with automatic dependency and model downloads. */
public final class LFM3VisionNode extends Node {
    {
        nodeDescription = "Answers prompts about images and video files locally with Liquid AI LFM3-VL-2B, with sampling and reasoning controls. Manages dependencies/model downloads, supports a persistent keep-loaded worker, and returns the answer, reasoning, and status.";
    }

    private final LFM3Support runner = new LFM3Support(this, LFM3Support.VISION);

    public LFM3VisionNode(Graph graph) {
        super(graph);
        runner.addAttributes();
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
