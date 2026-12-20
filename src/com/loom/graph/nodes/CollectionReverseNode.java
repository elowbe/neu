package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@NodeAliases({ "reverse" })
public class CollectionReverseNode extends Node {
    {
        nodeDescription = "Returns the elements of a JSONArray, List, or Java array in reverse order; reports unsupported or missing inputs through error.";
    }

    public CollectionReverseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        this.category = "COLLECTIONS";
    }

    @Override
    public void execute() {
        Object input = getAttributeValueAs("input", Object.class);

        if (input == null) {
            setAttributeValue("output", null);
            setAttributeValue("error", "Input is null");
            return;
        }

        try {
            Object result = reverseAny(input);
            setAttributeValue("output", result);
            setAttributeValue("error", null);
        } catch (IllegalArgumentException e) {
            setAttributeValue("output", null);
            setAttributeValue("error", e.getMessage());
        } catch (Exception e) {
            setAttributeValue("output", null);
            setAttributeValue("error", "Reverse failed: " + e.getMessage());
        }
    }

    private Object reverseAny(Object input) {
        if (input instanceof JSONArray) {
            return reverseJsonArray((JSONArray) input);
        }
        if (input instanceof List) {
            return reverseList((List<?>) input);
        }
        if (input.getClass().isArray()) {
            return reverseArray(input);
        }
        throw new IllegalArgumentException("Unsupported type: " + input.getClass().getName() +
                ". Supported: JSONArray, List, Array");
    }

    private JSONArray reverseJsonArray(JSONArray array) {
        JSONArray out = new JSONArray();
        for (int i = array.length() - 1; i >= 0; i--) {
            out.put(array.get(i));
        }
        return out;
    }

    private List<?> reverseList(List<?> list) {
        ArrayList<Object> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }

    private Object reverseArray(Object array) {
        int length = Array.getLength(array);
        Class<?> componentType = array.getClass().getComponentType();
        Object out = Array.newInstance(componentType, length);
        for (int i = 0; i < length; i++) {
            Object val = Array.get(array, length - 1 - i);
            Array.set(out, i, val);
        }
        return out;
    }
}


