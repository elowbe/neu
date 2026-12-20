package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class JsonArrayRemoveNode extends Node {
    {
        nodeDescription = "Removes an in-range zero-based element from the supplied JSONArray in place and outputs the same array; out-of-range indices leave it unchanged.";
    }

    public JsonArrayRemoveNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "index", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "updatedJsonArray", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONArray jsonArray = new JSONArray(getAttribute("jsonArray").getValue().toString());
        Integer index = (Integer) getAttribute("index").getValue();
        
        if (index >= 0 && index < jsonArray.length()) {
            jsonArray.remove(index);
        }
        setAttribute("updatedJsonArray", jsonArray);
    }
}