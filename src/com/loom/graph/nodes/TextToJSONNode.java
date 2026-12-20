package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONObject;
import org.json.JSONException;

public class TextToJSONNode extends Node {
    {
        nodeDescription = "Parses text as a JSON object and outputs a JSONObject, returning null for invalid or missing text; JSON arrays are not accepted.";
    }

    public TextToJSONNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "json", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String text = (String) getAttribute("text").getValue();
        if (text != null) {
            try {
                JSONObject json = new JSONObject(text);
                getAttribute("json").setValue(json);
            } catch (JSONException e) {
                System.err.println("Invalid JSON string: " + e.getMessage());
                getAttribute("json").setValue(null);
            }
        } else {
            System.err.println("No input text provided for TextToJSONNode");
            getAttribute("json").setValue(null);
        }
    }
}