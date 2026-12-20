package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

public class CollectionSwapNode extends Node {
    {
        nodeDescription = "Swaps the elements at zero-based indexA and indexB in a JSONArray, List, or Java array and returns the result; reports invalid indices or unsupported types.";
    }

    public CollectionSwapNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "indexA", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "indexB", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        this.category = "COLLECTIONS";
    }

    @Override
    public void execute() {
        Object input = getAttributeValueAs("input", Object.class);
        Integer indexA = getAttributeValueAs("indexA", Integer.class);
        Integer indexB = getAttributeValueAs("indexB", Integer.class);

        if (input == null) {
            setAttributeValue("output", null);
            setAttributeValue("error", "Input is null");
            return;
        }
        if (indexA == null || indexB == null) {
            setAttributeValue("output", null);
            setAttributeValue("error", "Both indices are required");
            return;
        }

        try {
            Object result = swapAny(input, indexA, indexB);
            setAttributeValue("output", result);
            setAttributeValue("error", null);
        } catch (IllegalArgumentException e) {
            setAttributeValue("output", null);
            setAttributeValue("error", e.getMessage());
        } catch (Exception e) {
            setAttributeValue("output", null);
            setAttributeValue("error", "Swap failed: " + e.getMessage());
        }
    }

    private Object swapAny(Object input, int a, int b) {
        if (a == b) return input; // No change

        if (input instanceof JSONArray) {
            return swapJsonArray((JSONArray) input, a, b);
        }
        if (input instanceof List) {
            return swapList((List<?>) input, a, b);
        }
        if (input.getClass().isArray()) {
            return swapArray(input, a, b);
        }
        throw new IllegalArgumentException("Unsupported type: " + input.getClass().getName() +
                ". Supported: JSONArray, List, Array");
    }

    private JSONArray swapJsonArray(JSONArray array, int a, int b) {
        int n = array.length();
        if (a < 0 || b < 0 || a >= n || b >= n) {
            throw new IllegalArgumentException("Index out of bounds for JSONArray of length " + n);
        }
        JSONArray out = new JSONArray();
        for (int i = 0; i < n; i++) {
            out.put(array.get(i));
        }
        Object va = out.get(a);
        Object vb = out.get(b);
        out.put(a, vb);
        out.put(b, va);
        return out;
    }

    private List<?> swapList(List<?> list, int a, int b) {
        int n = list.size();
        if (a < 0 || b < 0 || a >= n || b >= n) {
            throw new IllegalArgumentException("Index out of bounds for List of size " + n);
        }
        ArrayList<Object> copy = new ArrayList<>(list);
        Object va = copy.get(a);
        Object vb = copy.get(b);
        copy.set(a, vb);
        copy.set(b, va);
        return copy;
    }

    private Object swapArray(Object array, int a, int b) {
        int n = Array.getLength(array);
        if (a < 0 || b < 0 || a >= n || b >= n) {
            throw new IllegalArgumentException("Index out of bounds for array of length " + n);
        }
        Class<?> componentType = array.getClass().getComponentType();
        Object out = Array.newInstance(componentType, n);
        for (int i = 0; i < n; i++) {
            Array.set(out, i, Array.get(array, i));
        }
        Object va = Array.get(out, a);
        Object vb = Array.get(out, b);
        Array.set(out, a, vb);
        Array.set(out, b, va);
        return out;
    }
}


