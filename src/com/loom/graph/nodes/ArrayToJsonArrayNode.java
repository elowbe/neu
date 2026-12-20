package com.loom.graph.nodes;

// Extra Imports needed for propper function
import java.util.ArrayList;
import java.util.Collection;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.json.JSONArray;

// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ArrayToJsonArrayNode extends Node {
    {
        nodeDescription = "Converts a Java collection or object array to a JSONArray, or passes through an existing JSONArray; reports unsupported input types through error.";
    }

    public ArrayToJsonArrayNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, ArrayList.class, "inputList", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "outputArr", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
    	Object input = getAttribute("inputList").getValue();
        
        if (input == null) {
            getAttribute("output").setValue(null);
            getAttribute("error").setValue("Input array is null");
            return;
        }

        JSONArray result = null;
        if (input instanceof Collection) {
            result = new JSONArray(((Collection<?>) input));
        } else if (input instanceof JSONArray) {
            JSONArray jsonArray = (JSONArray) input;
          
            result = jsonArray;
        } else if (input.getClass().isArray()) {
            result = new JSONArray((Object[]) input);
        } else {
            getAttribute("error").setValue("Input is not an array-like object");
        }

        getAttribute("outputArr").setValue(result);
       
       
    }
}