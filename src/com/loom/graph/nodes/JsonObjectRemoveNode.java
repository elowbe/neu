package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

public class JsonObjectRemoveNode extends Node {
    {
        nodeDescription = "Copies a JSONObject through serialization, removes the requested key from the copy, and outputs it without changing the original object.";
    }

    public JsonObjectRemoveNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONObject.class, "jsonObject", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "updatedJsonObject", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONObject inputJsonObject = (JSONObject) getAttribute("jsonObject").getValue();
        JSONObject jsonObject = new JSONObject(inputJsonObject.toString());
        String key = (String) getAttribute("key").getValue();
        
        jsonObject.remove(key);
        setAttribute("updatedJsonObject", jsonObject);
    }
}