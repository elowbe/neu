package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

/**
 * Adds a new entry to a JSON database.
 * Validates the object against the database schema and unique constraints.
 * Returns the generated UUID for the new entry.
 */
public class JsonDatabaseAddNode extends Node {
    {
        nodeDescription = "Adds a JSON record to the label-selected JsonDatabaseManager database and returns its generated ID plus insertion status.";
    }

    public JsonDatabaseAddNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "object", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "id", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        Object objectInput = getAttribute("object").getValue();

        try {
            String id = JsonDatabaseManager.getInstance().add(label, objectInput);
            getAttribute("id").setValue(id);
            getAttribute("ok").setValue(true);
            getAttribute("message").setValue("Inserted");
        } catch (Exception e) {
            getAttribute("id").setValue(null);
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}


