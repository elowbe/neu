package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.LFM3Support;

/** Local Liquid AI LFM3-Omni-2B vision, audio, and speech, with automatic dependency and model downloads. */
public final class LFM3OmniNode extends Node {
    {
        nodeDescription = "Runs Liquid AI LFM3-Omni-2B locally over any mix of text, images, audio, and video to chat, transcribe, synthesize speech, voice chat, or translate. Manages dependencies/model downloads, supports a persistent keep-loaded worker, and returns text, a 24 kHz speech WAV path, and status.";
    }

    private final LFM3Support runner = new LFM3Support(this, LFM3Support.OMNI);

    public LFM3OmniNode(Graph graph) {
        super(graph);
        runner.addAttributes();
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
