package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.systemone.SystemOneSupport;

/** Local Liquid AI d1-2B decisions over text and images. */
public final class LFM3D1Node extends Node {
    {
        nodeDescription = "Answers typed questions about supplied state and optional images locally with Liquid AI d1-2B: yes/no, choices, scores, extracted text/numbers/dates, estimates, and bounding boxes. Manages dependencies/model downloads, supports a persistent keep-loaded worker, and returns structured results and status.";
    }

    private final SystemOneSupport runner = new SystemOneSupport(this, "d1", "d1-2B");

    public LFM3D1Node(Graph graph) {
        super(graph);
        runner.addAttributes();
        // Keeps the model in a persistent worker between runs; unchecking it,
        // deleting the node, or closing Neu unloads the model.
        addAttribute(new Attribute(this, Boolean.class, "keep-loaded", IOState.INPUT, false, false));
        async = true;
    }

    @Override public void execute() { runner.execute(); }
    @Override public void onRemoved() { runner.cancel(); runner.unload(); }
    @Override public void onGraphReset() { runner.cancel(); super.onGraphReset(); }
}
