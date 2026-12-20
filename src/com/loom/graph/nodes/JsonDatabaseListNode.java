package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class JsonDatabaseListNode extends Node {
    {
        nodeDescription = "Returns all records in the label-selected JSON database as a JSONArray with operation status.";
    }

    public JsonDatabaseListNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "list", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        try {
            JSONArray arr = JsonDatabaseManager.getInstance().list(label);
            getAttribute("list").setValue(arr);
            getAttribute("ok").setValue(true);
            getAttribute("message").setValue("OK");
        } catch (Exception e) {
            getAttribute("list").setValue(null);
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}


