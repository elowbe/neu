package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SyncNode extends Node {
    {
        nodeDescription = "Waits for its required inputs, then passes input 1 to _1 and input 2 to _2 to synchronize two graph branches.";
    }

    public SyncNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "1", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "_1", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, Object.class, "_2", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
       getAttribute("_1").setValue(getAttribute("1").getValue());
       getAttribute("_2").setValue(getAttribute("2").getValue());

    }
}