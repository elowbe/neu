package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

/**
 * Initializes or loads a JSON database with a schema.
 * Schema can include:
 * - "properties": object defining field types
 * - "required": array of required field names
 * - "unique": array of field names that must be unique across all entries
 */
public class JsonDatabaseInitNode extends Node {
    {
        nodeDescription = "Initializes a named JSON database with a schema; override recreates the database and optional backup preserves the prior data. Returns the active schema and status.";
    }

    public JsonDatabaseInitNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "schema", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "override", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "backup", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Object.class, "activeSchema", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String label = (String) getAttribute("label").getValue();
        Object schemaInput = getAttribute("schema").getValue();
        Boolean overrideValue = (Boolean) getAttribute("override").getValue();
        boolean override = overrideValue != null && overrideValue;
        Boolean backupValue = (Boolean) getAttribute("backup").getValue();
        boolean backup = backupValue != null && backupValue;

        try {
            JsonDatabaseManager.Database db = JsonDatabaseManager.getInstance().initDatabase(label, schemaInput, override, backup);
            getAttribute("ok").setValue(true);
            String message = override ? "Database recreated: " + label : "Database initialized: " + label;
            if (override && backup) {
                message += " (backed up)";
            }
            getAttribute("message").setValue(message);
            getAttribute("activeSchema").setValue(db.schema);
        } catch (Exception e) {
            getAttribute("ok").setValue(false);
            getAttribute("message").setValue(e.getMessage());
            getAttribute("activeSchema").setValue(null);
        }
    }
}


