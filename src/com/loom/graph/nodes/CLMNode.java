package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.SystemOneSupport;

/** CLM-v0.1-8B decisions with a local Qwen3-8B encoder and automatic downloads. */
public final class CLMNode extends Node {
    {
        nodeDescription = "Runs local CLM inference to answer typed questions about supplied state, with configurable device, token limit, and batch size. Automatically manages Python dependencies/model downloads and returns structured results and execution status.";
    }

    private final SystemOneSupport runner = new SystemOneSupport(this, "clm");
    public CLMNode(Graph graph) { super(graph); runner.addAttributes(); async = true; }
    @Override public void execute() { runner.execute(); }
    @Override public void onRemoved() { runner.cancel(); runner.unload(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
