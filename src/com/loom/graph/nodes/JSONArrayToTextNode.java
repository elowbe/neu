package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import org.json.JSONArray;
import org.json.JSONObject;

public class JSONArrayToTextNode extends Node {
    {
        nodeDescription = "Formats an array of objects containing name and description into repeated Name and Description text blocks; requires those keys on each object.";
    }

    public JSONArrayToTextNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "inputArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "formattedText", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONArray inputArray = (JSONArray) getAttribute("inputArray").getValue();
        
        if (inputArray == null) {
            getAttribute("formattedText").setValue(null);
            return;
        }

        StringBuilder output = new StringBuilder();
        
        for (int i = 0; i < inputArray.length(); i++) {
            JSONObject item = inputArray.getJSONObject(i);
            output.append("Name: ").append(item.getString("name")).append("\n");
            output.append("Description: ").append(item.getString("description")).append("\n\n");
        }

        getAttribute("formattedText").setValue(output.toString());
    }
}