package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import org.json.JSONArray;
import org.json.JSONObject;

public class BestMatchInJSONArrayNode extends Node {
    {
        nodeDescription = "Selects the object whose searchKey value has the highest case-insensitive normalized Levenshtein similarity to searchValue above matchThreshold. Currently reads a misspelled jsonArrau terminal, so the declared jsonArray input cannot be processed successfully.";
    }

    public BestMatchInJSONArrayNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchValue", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "matchThreshold", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "bestMatch", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Double.class, "matchScore", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONArray array =  getAttributeValueAs("jsonArrau", JSONArray.class);
        String key =  getAttributeValueAs("searchKey", String.class);
        String searchValue = (String) getAttribute("searchValue").getValue();
        Double threshold = (Double) getAttribute("matchThreshold").getValue();

        if (array == null || key == null || searchValue == null || threshold == null) {
            getAttribute("bestMatch").setValue(new JSONObject());
            getAttribute("matchScore").setValue(0.0);
            return;
        }

        JSONObject bestMatch = null;
        double bestScore = 0.0;

        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            if (obj.has(key)) {
                String value = obj.getString(key);
                double score = calculateSimilarity(searchValue.toLowerCase(), value.toLowerCase());
                if (score > bestScore && score >= threshold) {
                    bestScore = score;
                    bestMatch = obj;
                }
            }
        }

        getAttribute("bestMatch").setValue(bestMatch != null ? bestMatch : new JSONObject());
        getAttribute("matchScore").setValue(bestScore);
    }

    private double calculateSimilarity(String s1, String s2) {
        int longer = Math.max(s1.length(), s2.length());
        if (longer == 0) return 1.0;
        
        int distance = levenshteinDistance(s1, s2);
        return (longer - distance) / (double) longer;
    }

    private int levenshteinDistance(String s1, String s2) {
        int[] costs = new int[s2.length() + 1];
        for (int i = 0; i <= s1.length(); i++) {
            int lastValue = i;
            for (int j = 0; j <= s2.length(); j++) {
                if (i == 0) {
                    costs[j] = j;
                } else if (j > 0) {
                    int newValue = costs[j - 1];
                    if (s1.charAt(i - 1) != s2.charAt(j - 1)) {
                        newValue = Math.min(Math.min(newValue, lastValue), costs[j]) + 1;
                    }
                    costs[j - 1] = lastValue;
                    lastValue = newValue;
                }
            }
            if (i > 0) costs[s2.length()] = lastValue;
        }
        return costs[s2.length()];
    }
}