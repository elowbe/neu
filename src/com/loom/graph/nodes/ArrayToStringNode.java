package com.loom.graph.nodes;

// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports needed for proper function
import java.util.Collection;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.json.JSONArray;

public class ArrayToStringNode extends Node {
    {
        nodeDescription = "Joins elements of a collection, JSONArray, or Java object array into comma-and-space-separated text.";
    }

    public ArrayToStringNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object input = getAttribute("input").getValue();
        
        if (input == null) {
            getAttribute("output").setValue(null);
            return;
        }

        String result;
        if (input instanceof Collection) {
            result = ((Collection<?>) input).stream()
                    .map(Object::toString)
                    .collect(Collectors.joining(", "));
        } else if (input instanceof JSONArray) {
            JSONArray jsonArray = (JSONArray) input;
            result = Stream.iterate(0, i -> i < jsonArray.length(), i -> i + 1)
                    .map(i -> jsonArray.get(i).toString())
                    .collect(Collectors.joining(", "));
        } else if (input.getClass().isArray()) {
            result = Stream.of((Object[]) input)
                    .map(Object::toString)
                    .collect(Collectors.joining(", "));
        } else {
            result = "Input is not an array-like object";
        }

        getAttribute("output").setValue(result);
    }
}