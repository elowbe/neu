package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.LFM3Support;

/** Local Liquid AI LFM3-Audio-2B speech and audio understanding, with automatic dependency and model downloads. */
public final class LFM3AudioNode extends Node {
    {
        nodeDescription = "Runs Liquid AI LFM3-Audio-2B locally to chat about audio, transcribe, synthesize speech, voice chat, or translate across 19 languages and locales. Manages dependencies/model downloads, supports a persistent keep-loaded worker, and returns text, a 24 kHz speech WAV path, and status.";
    }

    private final LFM3Support runner = new LFM3Support(this, LFM3Support.AUDIO);

    public LFM3AudioNode(Graph graph) {
        super(graph);
        runner.addAttributes();
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
