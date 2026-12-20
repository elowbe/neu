package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class JsonDatabaseQueryNode extends Node {
    {
        nodeDescription = "Returns records from the label-selected JSON database whose key equals the supplied value, using JsonDatabaseManager's equality query.";
    }

    public JsonDatabaseQueryNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "results", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        String key = (String) getAttribute("key").getValue();
        Object value = getAttribute("value").getValue();
        try {
            JSONArray arr = JsonDatabaseManager.getInstance().queryEquals(label, key, value);
            getAttribute("results").setValue(arr);
            getAttribute("ok").setValue(true);
            getAttribute("message").setValue("OK");
        } catch (Exception e) {
            getAttribute("results").setValue(null);
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}


