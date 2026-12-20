package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.systemone.SystemOneSupport;

/** Local Laya typed decisions, with automatic dependency and model downloads. */
public final class LayaNode extends Node {
    {
        nodeDescription = "Runs local Laya inference to answer typed questions about supplied state, with checkpoint/device selection and optional persistent model loading. Automatically manages dependencies and models and returns structured results and status.";
    }

    private final SystemOneSupport runner = new SystemOneSupport(this, "laya");
    public LayaNode(Graph graph) {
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
