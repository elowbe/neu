package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONException;

public class JsonArrayLimitNode extends Node {
    {
        nodeDescription = "Keeps the last limit elements of a JSONArray in their original order and returns the number removed from the front; zero returns an empty array.";
    }

    public JsonArrayLimitNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "inputArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "limit", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "outputArray", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "removedCount", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONArray inputArray = getAttributeValueAs("inputArray", JSONArray.class);
        Integer limit = getAttributeValueAs("limit", Integer.class);
        
        if (inputArray == null || limit == null) {
            setError("Input array and limit cannot be null");
            return;
        }

        if (limit < 0) {
            setError("Limit cannot be negative");
            return;
        }

        try {
            JSONArray result = new JSONArray();
            int inputLength = inputArray.length();
            int startIndex = Math.max(0, inputLength - limit);
            int removedCount = startIndex;

            // Copy the most recent items
            for (int i = startIndex; i < inputLength; i++) {
                result.put(inputArray.get(i));
            }

            setAttributeValue("outputArray", result);
            setAttributeValue("removedCount", removedCount);
            setAttributeValue("error", null);

        } catch (JSONException e) {
            setError("Error processing JSON array: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputArray", null);
        setAttributeValue("removedCount", null);
        setAttributeValue("error", message);
    }
}