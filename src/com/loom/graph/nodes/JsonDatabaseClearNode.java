package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class JsonDatabaseClearNode extends Node {
    {
        nodeDescription = "Deletes all records from the label-selected JSON database and returns the cleared count and operation status.";
    }

    public JsonDatabaseClearNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "clearedCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        try {
            int count = JsonDatabaseManager.getInstance().clear(label);
            getAttribute("clearedCount").setValue(count);
            getAttribute("ok").setValue(true);
            getAttribute("message").setValue("Cleared");
        } catch (Exception e) {
            getAttribute("clearedCount").setValue(0);
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}





