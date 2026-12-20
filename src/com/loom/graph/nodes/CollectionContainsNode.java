package com.loom.graph.nodes;

import java.lang.reflect.Array;
import java.util.List;

import org.json.JSONArray;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Checks whether a value exists within a collection-like input.
 * Supported collection types: JSONArray, List, Java arrays, String (substring/character), and Video (frames list).
 */
public class CollectionContainsNode extends Node {
    {
        nodeDescription = "Tests membership in a JSONArray, List, Java array, or Video frame list, or substring presence in a String, and outputs a Boolean.";
    }

    public CollectionContainsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, java.util.ArrayList.class, "collection", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        Object collection = getAttribute("collection").getValue();
        Object valueToFind = getAttribute("value").getValue();

        if (collection == null || valueToFind == null) {
            getAttribute("output").setValue(null);
            return;
        }

        boolean contains = false;

        if (collection instanceof JSONArray) {
            JSONArray jsonArray = (JSONArray) collection;
            for (int i = 0; i < jsonArray.length(); i++) {
                Object element = jsonArray.get(i);
                if (areEqual(element, valueToFind)) {
                    contains = true;
                    break;
                }
            }
        } else if (collection instanceof List) {
            contains = ((List<?>) collection).contains(valueToFind);
        } else if (collection.getClass().isArray()) {
            int length = Array.getLength(collection);
            for (int i = 0; i < length; i++) {
                Object element = Array.get(collection, i);
                if (areEqual(element, valueToFind)) {
                    contains = true;
                    break;
                }
            }
        } else if (collection instanceof String) {
            String str = (String) collection;
            // Treat value as substring/character search
            contains = str.contains(String.valueOf(valueToFind));
        } else if (collection instanceof Video) {
            contains = ((Video) collection).getFrames().contains(valueToFind);
        } else {
            throw new IllegalArgumentException("Unsupported input type: " + collection.getClass().getName());
        }

        getAttribute("output").setValue(contains);
    }

    private boolean areEqual(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.equals(b);
    }
}


