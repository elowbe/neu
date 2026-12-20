package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.LFM3FineTuneSupport;

/** Fine-tunes Liquid AI LFM3-1.7B locally into a LoRA adapter or a fully trained model. */
public final class LFM3FineTuneNode extends Node {
    {
        nodeDescription = "Fine-tunes Liquid AI LFM3-1.7B locally on chat, prompt/completion, or raw-text rows (a JSONL/JSON file, text, or list). Trains a LoRA adapter or all weights, manages dependencies/model downloads, and outputs the result directory for LFM3TextNode's adapter input.";
    }

    private final LFM3FineTuneSupport runner = new LFM3FineTuneSupport(this);

    public LFM3FineTuneNode(Graph graph) {
        super(graph);
        runner.addAttributes();
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
