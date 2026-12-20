package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiIsDestroyedNode extends Node {
    {
        nodeDescription = "Returns whether a supplied Display has been destroyed; returns false when no valid Display is provided.";
    }


    public UiIsDestroyedNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Display.class, "display", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "is-destroyed", IOState.OUTPUT, false));
        category = "UI";
    }

    @Override
    public void execute() {
        Display display = getAttribute("display").getValue() instanceof Display
                ? (Display) getAttribute("display").getValue()
                : null;
        
        boolean isDestroyed = false;
        if (display != null) {
            isDestroyed = display.isDestroyed();
        }
        
        getAttribute("is-destroyed").setValue(isDestroyed);
    }
} 