package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONObject;

public class TopNScoreNode extends Node {
    {
        nodeDescription = "Sorts JSONArray objects containing score and id by score ascending or descending and returns up to topN results containing score, id, and one-based rank.";
    }

    
    public TopNScoreNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "jsonArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "topN", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "topResults", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "sortOrder", IOState.INPUT, false));
        
        // Set default values
        Attribute topNAttr = new Attribute(this, Integer.class, "topN", IOState.INPUT, false);
        topNAttr.setValue(10);
        addAttribute(topNAttr);
        
        Attribute sortOrderAttr = new Attribute(this, String.class, "sortOrder", IOState.INPUT, false);
        sortOrderAttr.setValue("desc");
        addAttribute(sortOrderAttr);
    }

    @Override
    public void execute() {
        Object jsonArrayObj = getAttributeValueAs("jsonArray", JSONArray.class);
        Integer topN = getAttributeValueAs("topN", Integer.class);
        String sortOrder = (String) getAttribute("sortOrder").getValue().toString();
        
        if (topN == null) {
            topN = 10;
        }
        
        if (sortOrder == null) {
            sortOrder = "desc";
        }
        
        try {
            // Convert input to JSONArray
            JSONArray jsonArray = (JSONArray) jsonArrayObj;
            
            if (jsonArray == null || jsonArray.length() == 0) {
                setAttribute("topResults", new JSONArray());
                return;
            }
            
            // Parse the JSON array and extract score/id pairs
            List<ScoreItem> items = new ArrayList<>();
            
            for (int i = 0; i < jsonArray.length(); i++) {
                try {
                    JSONObject item = jsonArray.getJSONObject(i);
                    
                    if (item.has("score") && item.has("id")) {
                        double score = item.getDouble("score");
                        String id = item.getString("id");
                        
                        items.add(new ScoreItem(score, id));
                    }
                } catch (Exception e) {
                    System.err.println("Error parsing item at index " + i + ": " + e.getMessage());
                    // Continue with other items
                }
            }
            
            // Sort items based on score
            if ("desc".equalsIgnoreCase(sortOrder)) {
                Collections.sort(items, Collections.reverseOrder());
            } else {
                Collections.sort(items);
            }
            
            // Take top N results
            JSONArray topResults = new JSONArray();
            int count = Math.min(topN, items.size());
            
            for (int i = 0; i < count; i++) {
                ScoreItem item = items.get(i);
                JSONObject result = new JSONObject();
                result.put("score", item.score);
                result.put("id", item.id);
                result.put("rank", i + 1);
                topResults.put(result);
            }
            
            setAttribute("topResults", topResults);
            
        } catch (Exception e) {
            System.err.println("Error processing top N scores: " + e.getMessage());
            setAttribute("topResults", new JSONArray());
        }
    }
    
    /**
     * Converts various input types to a JSONArray
     */
    private JSONArray convertToJSONArray(Object obj) {
        if (obj == null) {
            return null;
        }
        
        if (obj instanceof JSONArray) {
            return (JSONArray) obj;
        }
        
        if (obj instanceof String) {
            try {
                return new JSONArray((String) obj);
            } catch (Exception e) {
                System.err.println("Error parsing JSON string: " + e.getMessage());
                return null;
            }
        }
        
        if (obj instanceof List) {
            List<?> list = (List<?>) obj;
            JSONArray jsonArray = new JSONArray();
            for (Object item : list) {
                if (item instanceof JSONObject) {
                    jsonArray.put(item);
                } else if (item instanceof String) {
                    try {
                        jsonArray.put(new JSONObject((String) item));
                    } catch (Exception e) {
                        // Skip invalid items
                    }
                }
            }
            return jsonArray;
        }
        
        if (obj instanceof ArrayList) {
            ArrayList<?> arrayList = (ArrayList<?>) obj;
            JSONArray jsonArray = new JSONArray();
            for (Object item : arrayList) {
                if (item instanceof JSONObject) {
                    jsonArray.put(item);
                } else if (item instanceof String) {
                    try {
                        jsonArray.put(new JSONObject((String) item));
                    } catch (Exception e) {
                        // Skip invalid items
                    }
                }
            }
            return jsonArray;
        }
        
        return null;
    }
    
    /**
     * Helper class to hold score and id pairs for sorting
     */
    private static class ScoreItem implements Comparable<ScoreItem> {
        final double score;
        final String id;
        
        ScoreItem(double score, String id) {
            this.score = score;
            this.id = id;
        }
        
        @Override
        public int compareTo(ScoreItem other) {
            return Double.compare(this.score, other.score);
        }
        
        @Override
        public String toString() {
            return "ScoreItem{score=" + score + ", id='" + id + "'}";
        }
    }
}

