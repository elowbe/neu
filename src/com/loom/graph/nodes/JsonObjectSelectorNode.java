package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports needed for proper function
import org.json.JSONArray;
import org.json.JSONObject;

public class JsonObjectSelectorNode extends Node {
    {
        nodeDescription = "Selects the first object in a JSONArray whose named or dot-separated nested property converted to text exactly equals searchValue; returns the object and zero-based index.";
    }

    public JsonObjectSelectorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "propertyName", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchValue", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "selectedObject", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "selectedIndex", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    /**
     * Gets a value from a JSONObject using dot notation (e.g., "user.username" or "addresses.zipcode")
     * @param obj The JSONObject to search in
     * @param propertyPath The property path, which may contain dots for nested properties
     * @return The value as a String, or null if the path doesn't exist
     */
    private String getNestedPropertyValue(JSONObject obj, String propertyPath) {
        if (obj == null || propertyPath == null || propertyPath.isEmpty()) {
            return null;
        }
        
        // If no dots, use simple property access
        if (!propertyPath.contains(".")) {
            if (obj.has(propertyPath)) {
                Object value = obj.get(propertyPath);
                return value != null ? value.toString() : null;
            }
            return null;
        }
        
        // Split by dots and navigate through nested objects
        String[] parts = propertyPath.split("\\.");
        Object current = obj;
        
        try {
            // Navigate through all parts except the last one
            for (int i = 0; i < parts.length - 1; i++) {
                if (current instanceof JSONObject) {
                    JSONObject currentObj = (JSONObject) current;
                    if (currentObj.has(parts[i])) {
                        current = currentObj.get(parts[i]);
                    } else {
                        return null; // Path doesn't exist
                    }
                } else {
                    return null; // Intermediate value is not a JSONObject
                }
            }
            
            // Get the final value
            if (current instanceof JSONObject) {
                JSONObject finalObj = (JSONObject) current;
                String finalKey = parts[parts.length - 1];
                if (finalObj.has(finalKey)) {
                    Object value = finalObj.get(finalKey);
                    return value != null ? value.toString() : null;
                }
            }
            
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void execute() {
        JSONArray jsonArray = (JSONArray) getAttribute("jsonArray").getValue();
        String propertyName = (String) getAttribute("propertyName").getValue();
        String searchValue = (String) getAttribute("searchValue").getValue();

        if (jsonArray == null || propertyName == null || searchValue == null) {
            getAttribute("selectedObject").setValue(null);
            getAttribute("selectedIndex").setValue(null);
            getAttribute("error").setValue("Input values cannot be null");
            return;
        }

        try {
            for (int i = 0; i < jsonArray.length(); i++) {
                JSONObject obj = jsonArray.getJSONObject(i);
                String propertyValue = getNestedPropertyValue(obj, propertyName);
                if (propertyValue != null && searchValue.equals(propertyValue)) {
                    getAttribute("selectedObject").setValue(obj);
                    getAttribute("selectedIndex").setValue(i);
                    getAttribute("error").setValue(null);
                    return;
                }
            }
            
            // If no match is found
            getAttribute("selectedObject").setValue(null);
            getAttribute("selectedIndex").setValue(null);
            getAttribute("error").setValue("No object found with " + propertyName + " = " + searchValue);
            
        } catch (Exception e) {
            getAttribute("selectedObject").setValue(null);
            getAttribute("selectedIndex").setValue(null);
            getAttribute("error").setValue("Error processing JSON: " + e.getMessage());
        }
    }
}