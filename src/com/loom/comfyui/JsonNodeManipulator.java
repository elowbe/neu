package com.loom.comfyui;
import java.util.Iterator;

import org.json.JSONArray;
import org.json.JSONObject;

public class JsonNodeManipulator {
    private JSONObject root;

    public JsonNodeManipulator() {
    }
    
    public void setWorkflow(Object workflowJSON){
        this.root = new JSONObject(workflowJSON.toString());
    }

    public void setInput(String selector, String inputName, Object value) {
        if (selector == null) {
            return;
        }
        String idToMatch = selector.startsWith("#") ? selector.substring(1) : selector;
        // Exact keys always win. This supports numeric IDs, string IDs, and nested
        // execution IDs of any depth (for example 1:2:3).
        boolean isId = root.has(idToMatch);

        for (String key : root.keySet()) {
            JSONObject node = root.getJSONObject(key);
            if (isId && key.equals(idToMatch)) {
                setNodeInput(node, inputName, value);
            } else if (!isId && node.has("class_type") && node.getString("class_type").equals(selector)) {
                // Match by class type
                setNodeInput(node, inputName, value);
            }
        }
    }

    private void setNodeInput(JSONObject node, String inputName, Object value) {
        JSONObject inputs = node.getJSONObject("inputs");
        inputs.put(inputName, value);
    }

    private void setParameterById(String id, String inputName, Object value) {
        JSONObject node = findNodeById(root, id);
        if (node != null) {
            JSONObject inputs = node.getJSONObject("inputs");
            inputs.put(inputName, value);
        }
    }

    private void setParameterByClassType(String classType, String inputName, Object value) {
        findAllNodesByClassType(root, classType).forEach(node -> {
            JSONObject inputs = ((JSONObject) node).getJSONObject("inputs");
            inputs.put(inputName, value);
        });
    }

    private JSONObject findNodeById(JSONObject node, String id) {
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key.equals(id)) {
                return node.getJSONObject(key);
            }
            if (node.get(key) instanceof JSONObject) {
                JSONObject found = findNodeById(node.getJSONObject(key), id);
                if (found != null) return found;
            }
        }
        return null;
    }

    private JSONArray findAllNodesByClassType(JSONObject node, String classType) {
        JSONArray foundNodes = new JSONArray();
        Iterator<String> keys = node.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (node.get(key) instanceof JSONObject) {
                JSONObject childNode = node.getJSONObject(key);
                if (childNode.has("class_type") && childNode.getString("class_type").equals(classType)) {
                    foundNodes.put(childNode);
                }
                JSONArray moreNodes = findAllNodesByClassType(childNode, classType);
                for (int i = 0; i < moreNodes.length(); i++) {
                    foundNodes.put(moreNodes.get(i));
                }
            }
        }
        return foundNodes;
    }

    public String getJsonString() {
        return root.toString(4); // Pretty print with 4 space indentation
    }
    public JSONObject getRoot() {
        return root; // Pretty print with 4 space indentation
    }

  
}
