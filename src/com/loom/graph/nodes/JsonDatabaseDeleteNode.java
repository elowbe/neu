package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class JsonDatabaseDeleteNode extends Node {
    {
        nodeDescription = "Deletes the record with the given ID from the label-selected JSON database and reports whether it was found and removed.";
    }

    public JsonDatabaseDeleteNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "id", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        String id = (String) getAttribute("id").getValue();
        try {
            boolean removed = JsonDatabaseManager.getInstance().delete(label, id);
            getAttribute("ok").setValue(removed);
            getAttribute("message").setValue(removed ? "Deleted" : "Not found");
        } catch (Exception e) {
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}


