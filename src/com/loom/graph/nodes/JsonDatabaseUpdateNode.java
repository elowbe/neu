package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Updates an existing entry in a JSON database by ID.
 * Validates the updated object against the database schema and unique constraints.
 * Preserves the original id and addedAt timestamp.
 */
public class JsonDatabaseUpdateNode extends Node {
    {
        nodeDescription = "Updates the record identified by label and ID with the supplied object and reports whether a matching record was updated.";
    }

    public JsonDatabaseUpdateNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "id", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "object", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        String id = (String) getAttribute("id").getValue();
        Object objectInput = getAttribute("object").getValue();
        try {
            boolean updated = JsonDatabaseManager.getInstance().update(label, id, objectInput);
            getAttribute("ok").setValue(updated);
            getAttribute("message").setValue(updated ? "Updated" : "Not found");
        } catch (Exception e) {
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
        }
    }
}


