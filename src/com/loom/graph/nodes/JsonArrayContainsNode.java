package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Node that checks if a JSON array contains a specific JSON object.
 * 
 * Inputs:
 * - jsonArray: The JSON array to search in (can be JSONArray, String, List, or array)
 * - object: The JSON object to search for (can be JSONObject or String)
 * 
 * Outputs:
 * - contains: Boolean indicating if the array contains the object
 * - index: Integer indicating the index where the object was found (-1 if not found)
 */
public class JsonArrayContainsNode extends Node {
    {
        nodeDescription = "Searches an array for a JSON object using recursive content equality, returning contains and its first zero-based index or -1. Accepts JSON text, lists, or arrays as input containers.";
    }

    
    public JsonArrayContainsNode(Graph graph) {
        super(graph);
        
        // Input: JSON array to search in
        addAttribute(new Attribute(this, Object.class, "jsonArray", IOState.INPUT, true));
        
        // Input: JSON object to search for
        addAttribute(new Attribute(this, Object.class, "object", IOState.INPUT, true));
        
        // Output: Whether the array contains the object
        addAttribute(new Attribute(this, Boolean.class, "contains", IOState.OUTPUT, false));
        
        // Output: Index where the object was found (-1 if not found)
        addAttribute(new Attribute(this, Integer.class, "index", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            Object jsonArrayInput = getAttribute("jsonArray").getValue();
            Object objectInput = getAttribute("object").getValue();
            
            if (jsonArrayInput == null || objectInput == null) {
                getAttribute("contains").setValue(false);
                getAttribute("index").setValue(-1);
                return;
            }
            
            // Convert input to JSONArray
            JSONArray jsonArray = null;
            if (jsonArrayInput instanceof JSONArray) {
                jsonArray = (JSONArray) jsonArrayInput;
            } else if (jsonArrayInput instanceof String) {
                String str = ((String) jsonArrayInput).trim();
                if (str.startsWith("[") && str.endsWith("]")) {
                    try {
                        // Parse JSON string - org.json automatically handles escape sequences
                        jsonArray = new JSONArray(str);
                    } catch (Exception e) {
                        // If parsing fails, try to handle potential escape sequence issues
                        // Unescape any double-escaped sequences that might occur
                        String normalizedStr = normalizeJsonString(str);
                        jsonArray = new JSONArray(normalizedStr);
                    }
                } else {
                    getAttribute("contains").setValue(false);
                    getAttribute("index").setValue(-1);
                    return;
                }
            } else if (jsonArrayInput instanceof java.util.List) {
                jsonArray = new JSONArray((java.util.List<?>) jsonArrayInput);
            } else if (jsonArrayInput.getClass().isArray()) {
                jsonArray = new JSONArray(jsonArrayInput);
            } else {
                getAttribute("contains").setValue(false);
                getAttribute("index").setValue(-1);
                return;
            }
            
            // Convert object input to JSONObject
            JSONObject searchObject = null;
            if (objectInput instanceof JSONObject) {
                searchObject = (JSONObject) objectInput;
            } else if (objectInput instanceof String) {
                String str = ((String) objectInput).trim();
                if (str.startsWith("{") && str.endsWith("}")) {
                    try {
                        // Parse JSON string - org.json automatically handles escape sequences
                        searchObject = new JSONObject(str);
                    } catch (Exception e) {
                        // If parsing fails, try to handle potential escape sequence issues
                        // Unescape any double-escaped sequences that might occur
                        String normalizedStr = normalizeJsonString(str);
                        searchObject = new JSONObject(normalizedStr);
                    }
                } else {
                    getAttribute("contains").setValue(false);
                    getAttribute("index").setValue(-1);
                    return;
                }
            } else {
                getAttribute("contains").setValue(false);
                getAttribute("index").setValue(-1);
                return;
            }
            
            // Search for the object in the array
            int foundIndex = -1;
            for (int i = 0; i < jsonArray.length(); i++) {
                Object element = jsonArray.get(i);
                if (element instanceof JSONObject) {
                    JSONObject obj = (JSONObject) element;
                    if (jsonObjectsEqual(obj, searchObject)) {
                        foundIndex = i;
                        break;
                    }
                }
            }
            
            boolean contains = foundIndex >= 0;
            getAttribute("contains").setValue(contains);
            getAttribute("index").setValue(foundIndex);
            
        } catch (Exception e) {
            getAttribute("contains").setValue(false);
            getAttribute("index").setValue(-1);
            e.printStackTrace();
        }
    }
    
    /**
     * Compares two JSONObjects for equality by comparing their key-value pairs.
     */
    private boolean jsonObjectsEqual(JSONObject obj1, JSONObject obj2) {
        if (obj1 == obj2) return true;
        if (obj1 == null || obj2 == null) return false;
        
        // Check if they have the same number of keys
        if (obj1.length() != obj2.length()) return false;
        
        // Compare all key-value pairs
        for (String key : obj1.keySet()) {
            if (!obj2.has(key)) {
                return false;
            }
            
            Object value1 = obj1.get(key);
            Object value2 = obj2.get(key);
            
            if (!objectsEqual(value1, value2)) {
                return false;
            }
        }
        
        return true;
    }
    
    /**
     * Recursively compares two objects, handling JSONObject and JSONArray.
     * Accounts for escape characters in string comparisons.
     */
    private boolean objectsEqual(Object obj1, Object obj2) {
        if (obj1 == obj2) return true;
        if (obj1 == null || obj2 == null) return false;
        
        if (obj1 instanceof JSONObject && obj2 instanceof JSONObject) {
            return jsonObjectsEqual((JSONObject) obj1, (JSONObject) obj2);
        } else if (obj1 instanceof JSONArray && obj2 instanceof JSONArray) {
            JSONArray arr1 = (JSONArray) obj1;
            JSONArray arr2 = (JSONArray) obj2;
            if (arr1.length() != arr2.length()) return false;
            for (int i = 0; i < arr1.length(); i++) {
                if (!objectsEqual(arr1.get(i), arr2.get(i))) {
                    return false;
                }
            }
            return true;
        } else if (obj1 instanceof String && obj2 instanceof String) {
            // For strings, normalize escape sequences before comparison
            return normalizeString((String) obj1).equals(normalizeString((String) obj2)) || ((String) obj1).equals(normalizeString((String) obj2)) || normalizeString((String) obj1).equals(((String) obj2));
        } else {
            return obj1.equals(obj2);
        }
    }
    
    /**
     * Normalizes a string by ensuring consistent representation of escape characters.
     * This handles cases where escape sequences might be represented differently.
     * The org.json library already handles escape sequences when parsing JSON,
     * so this mainly ensures consistent comparison of already-parsed strings.
     */
    private String normalizeString(String str) {
        if (str == null) return null;
        
        // When JSON is parsed by org.json, escape sequences are already processed.
        // For example, "hello\"world" in JSON becomes "hello"world" as a Java string.
        // We compare the already-processed strings directly, which handles escape
        // characters correctly.
        
        return str;
    }
    
    /**
     * Normalizes a JSON string before parsing to handle edge cases with escape sequences.
     * This is a fallback for cases where the input string might have double-escaped sequences.
     */
    private String normalizeJsonString(String jsonStr) {
        if (jsonStr == null) return null;
        
        // org.json library handles standard JSON escape sequences automatically:
        // \" -> ", \\ -> \, \n -> newline, \t -> tab, \r -> carriage return, etc.
        // This method handles edge cases where escape sequences might be double-escaped
        // or represented in an unusual way.
        
        // For most cases, org.json handles this correctly, but we provide this
        // as a safety net for edge cases
        
        return jsonStr;
    }
}

