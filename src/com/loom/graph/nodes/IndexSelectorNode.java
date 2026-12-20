package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "index", "item at", "element at", "nth", "get item" })
public class IndexSelectorNode extends Node {
    {
        nodeDescription = "Returns an element from a JSONArray, List, Java array, string, or Video frame list using a zero-based index; negative indices count backward from the end.";
    }

    public IndexSelectorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, ArrayList.class, "array", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "index", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        Object input = getAttribute("array").getValue();
        Integer index = getAttributeValueAs("index", Number.class).intValue();

        if (input != null && index != null) {
                int normalizedIndex = normalizeIndex(input, index);
                Object result = null;
                if (input instanceof JSONArray) {
                    result = ((JSONArray) input).get(normalizedIndex);
                } else if (input instanceof List) {
                    result = ((List<?>) input).get(normalizedIndex);
                } else if (input.getClass().isArray()) {
                    result = java.lang.reflect.Array.get(input, normalizedIndex);
                } else if (input instanceof String) {
                    result = ((String) input).charAt(normalizedIndex);
                } else if (input instanceof Video) {
                    result = ((Video) input).getFrames().get(normalizedIndex);
                }  else {
                    throw new IllegalArgumentException("Unsupported input type: " + input.getClass().getName());
                }
                getAttribute("output").setValue(result);
           
        } else {
           // getAttribute("output").setValue("");
        }
    }

    private int normalizeIndex(Object input, int index) {
        int size;
        if (input instanceof JSONArray) {
            size = ((JSONArray) input).length();
        } else if (input instanceof List) {
            size = ((List<?>) input).size();
        } else if (input.getClass().isArray()) {
            size = java.lang.reflect.Array.getLength(input);
        } else if (input instanceof String) {
            size = ((String) input).length();
        } else if (input instanceof Video) {
            size = ((Video) input).getFrames().size();
        } else {
            return index;
        }

        if (index < 0) {
            return size + index;
        }
        return index;
    }
}