package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

public class JsonDatabaseGetNode extends Node {
    {
        nodeDescription = "Retrieves a record by label and ID from JsonDatabaseManager, returning the object and a found/status message.";
    }

    public JsonDatabaseGetNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "id", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "object", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        String id = (String) getAttribute("id").getValue();
        try {
            JSONObject obj = JsonDatabaseManager.getInstance().getById(label, id);
            if (obj == null) {
                getAttribute("object").setValue(null);
                getAttribute("ok").setValue(false);
                getAttribute("message").setValue("Not found");
                return;
            }
            getAttribute("object").setValue(obj);
            getAttribute("ok").setValue(true);
            getAttribute("message").setValue("OK");
        } catch (Exception e) {
            getAttribute("object").setValue(null);
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}


