package com.loom.graph;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public abstract class BaseMacroNode extends Node {
    {
        nodeDescription = "Base for action nodes that report a Boolean success result and a textual message; subclasses implement the action.";
    }

    public BaseMacroNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, true));
    }

    protected void setResult(boolean success, String message) {
        getAttribute("success").setValue(success);
        getAttribute("message").setValue(message);
    }
}