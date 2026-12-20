package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.systemone.SystemOneSupport;

/** Local Liquid AI d1 decisions over text and images, with automatic dependency and model downloads. */
public final class D1Node extends Node {
    {
        nodeDescription = "Runs the local D1 backend to answer typed questions about supplied state and optional images. Manages dependencies/model downloads, supports device/model selection and a persistent keep-loaded worker, and returns structured results and status.";
    }

    private final SystemOneSupport runner = new SystemOneSupport(this, "d1");
    public D1Node(Graph graph) {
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
