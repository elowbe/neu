package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

public class JsonObjectCreateNode extends Node {
    {
        nodeDescription = "Parses initialJson into a JSONObject, or creates an empty mutable JSONObject when the text is blank.";
    }

    public JsonObjectCreateNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "initialJson", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "jsonObject", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String initialJson = (String) getAttribute("initialJson").getValue();
        JSONObject jsonObject;
        
        if (initialJson != null && !initialJson.trim().isEmpty()) {
            jsonObject = new JSONObject(initialJson);
        } else {
            jsonObject = new JSONObject();
        }
        
        setAttribute("jsonObject", jsonObject);
    }
}