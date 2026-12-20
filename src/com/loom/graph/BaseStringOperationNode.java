package com.loom.graph;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public abstract class BaseStringOperationNode extends Node {
    {
        nodeDescription = "Base for text operation nodes with a shared output terminal; subclasses implement the transformation.";
    }

    public BaseStringOperationNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, true));
    }

    protected void setOutput(Object result) {
        getAttribute("output").setValue(result);
    }
}