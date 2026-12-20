package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class JsonArrayCreateNode extends Node {
    {
        nodeDescription = "Parses initialJson into a JSONArray, or creates an empty mutable JSONArray when the text is blank.";
    }

    public JsonArrayCreateNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "initialJson", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String initialJson = (String) getAttribute("initialJson").getValue();
        JSONArray jsonArray;
        
        if (initialJson != null && !initialJson.trim().isEmpty()) {
            jsonArray = new JSONArray(initialJson);
        } else {
            jsonArray = new JSONArray();
        }
        
        setAttribute("jsonArray", jsonArray);
    }
}