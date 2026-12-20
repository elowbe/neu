package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ClaudeModelSelectorNode extends Node {
    {
        nodeDescription = "Resolves a model name or alias against the node's built-in Claude model table, optionally using fuzzy matching; returns the selected identifier, confidence, suggestions, and all known model names.";
    }

    
    // Comprehensive mapping of short names to full model names
    private static final Map<String, String> MODEL_MAPPINGS = new HashMap<>();
    private static final List<String> ALL_MODELS = new ArrayList<>();
    
    static {
        // Claude 4 models
        MODEL_MAPPINGS.put("opus 4", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("opus4", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("opus", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("claude opus 4", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("claude opus", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("claude-4-opus", "claude-4-opus-20250514");
        
        MODEL_MAPPINGS.put("sonnet 4", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("sonnet4", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("sonnet", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("claude sonnet 4", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("claude sonnet", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("claude-4-sonnet", "claude-4-sonnet-20250514");
        
        MODEL_MAPPINGS.put("haiku 4", "claude-4-haiku-20250514");
        MODEL_MAPPINGS.put("haiku4", "claude-4-haiku-20250514");
        MODEL_MAPPINGS.put("haiku", "claude-4-haiku-20250514");
        MODEL_MAPPINGS.put("claude haiku 4", "claude-4-haiku-20250514");
        MODEL_MAPPINGS.put("claude haiku", "claude-4-haiku-20250514");
        MODEL_MAPPINGS.put("claude-4-haiku", "claude-4-haiku-20250514");
        
        // Claude 3.5 models
        MODEL_MAPPINGS.put("sonnet 3.5", "claude-3-5-sonnet-20241022");
        MODEL_MAPPINGS.put("sonnet 3.5 oct", "claude-3-5-sonnet-20241022");
        MODEL_MAPPINGS.put("sonnet 3.5 october", "claude-3-5-sonnet-20241022");
        MODEL_MAPPINGS.put("sonnet 3.5 june", "claude-3-5-sonnet-20240620");
        MODEL_MAPPINGS.put("sonnet 3.5 june 2024", "claude-3-5-sonnet-20240620");
        MODEL_MAPPINGS.put("claude sonnet 3.5", "claude-3-5-sonnet-20241022");
        MODEL_MAPPINGS.put("claude-3-5-sonnet", "claude-3-5-sonnet-20241022");
        
        MODEL_MAPPINGS.put("haiku 3.5", "claude-3-5-haiku-20241022");
        MODEL_MAPPINGS.put("claude haiku 3.5", "claude-3-5-haiku-20241022");
        MODEL_MAPPINGS.put("claude-3-5-haiku", "claude-3-5-haiku-20241022");
        
        // Claude 3.7 models
        MODEL_MAPPINGS.put("sonnet 3.7", "claude-3-7-sonnet-20241022");
        MODEL_MAPPINGS.put("sonnet 3.7 oct", "claude-3-7-sonnet-20241022");
        MODEL_MAPPINGS.put("sonnet 3.7 october", "claude-3-7-sonnet-20241022");
        MODEL_MAPPINGS.put("claude sonnet 3.7", "claude-3-7-sonnet-20241022");
        MODEL_MAPPINGS.put("claude-3-7-sonnet", "claude-3-7-sonnet-20241022");
        
        // Claude 3 models (older versions)
        MODEL_MAPPINGS.put("opus 3", "claude-3-opus-20240229");
        MODEL_MAPPINGS.put("opus3", "claude-3-opus-20240229");
        MODEL_MAPPINGS.put("claude opus 3", "claude-3-opus-20240229");
        MODEL_MAPPINGS.put("claude-3-opus", "claude-3-opus-20240229");
        
        MODEL_MAPPINGS.put("sonnet 3", "claude-3-sonnet-20240229");
        MODEL_MAPPINGS.put("sonnet3", "claude-3-sonnet-20240229");
        MODEL_MAPPINGS.put("claude sonnet 3", "claude-3-sonnet-20240229");
        MODEL_MAPPINGS.put("claude-3-sonnet", "claude-3-sonnet-20240229");
        
        MODEL_MAPPINGS.put("haiku 3", "claude-3-haiku-20240307");
        MODEL_MAPPINGS.put("haiku3", "claude-3-haiku-20240307");
        MODEL_MAPPINGS.put("claude haiku 3", "claude-3-haiku-20240307");
        MODEL_MAPPINGS.put("claude-3-haiku", "claude-3-haiku-20240307");
        
        // Latest versions (without dates)
        MODEL_MAPPINGS.put("opus latest", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("sonnet latest", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("haiku latest", "claude-4-haiku-20250514");
        
        // Default mappings
        MODEL_MAPPINGS.put("default", "claude-4-sonnet-20250514");
        MODEL_MAPPINGS.put("best", "claude-4-opus-20250514");
        MODEL_MAPPINGS.put("fastest", "claude-4-haiku-20250514");
        MODEL_MAPPINGS.put("cheapest", "claude-4-haiku-20250514");
        
        // Add all unique model names to the list
        for (String model : MODEL_MAPPINGS.values()) {
            if (!ALL_MODELS.contains(model)) {
                ALL_MODELS.add(model);
            }
        }
    }

    public ClaudeModelSelectorNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "modelName", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "fuzzyMatch", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "caseSensitive", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "selectedModel", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "found", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "confidence", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "suggestions", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "allModels", IOState.OUTPUT, false));
        
        // Set default values
        Attribute fuzzyMatch = new Attribute(this, Boolean.class, "fuzzyMatch", IOState.INPUT, false);
        fuzzyMatch.setValue(true);
        addAttribute(fuzzyMatch);
        
        Attribute caseSensitive = new Attribute(this, Boolean.class, "caseSensitive", IOState.INPUT, false);
        caseSensitive.setValue(false);
        addAttribute(caseSensitive);
    }

    @Override
    public void execute() {
        String modelName = (String) getAttribute("modelName").getValue();
        Boolean fuzzyMatch = getAttributeValueAs("fuzzyMatch", Boolean.class);
        Boolean caseSensitive = getAttributeValueAs("caseSensitive", Boolean.class);
        
        if (fuzzyMatch == null) fuzzyMatch = true;
        if (caseSensitive == null) caseSensitive = false;
        
        if (modelName == null || modelName.trim().isEmpty()) {
            setAttribute("selectedModel", "");
            setAttribute("found", false);
            setAttribute("confidence", "no_input");
            setAttribute("suggestions", new JSONArray());
            setAttribute("allModels", new JSONArray(ALL_MODELS));
            return;
        }
        
        String normalizedInput = caseSensitive ? modelName.trim() : modelName.trim().toLowerCase();
        
        // First try exact match
        String exactMatch = MODEL_MAPPINGS.get(normalizedInput);
        if (exactMatch != null) {
            setAttribute("selectedModel", exactMatch);
            setAttribute("found", true);
            setAttribute("confidence", "exact");
            setAttribute("suggestions", new JSONArray());
            setAttribute("allModels", new JSONArray(ALL_MODELS));
            return;
        }
        
        // If fuzzy matching is enabled, try fuzzy match
        if (fuzzyMatch) {
            ModelMatch bestMatch = findBestFuzzyMatch(normalizedInput, caseSensitive);
            
            if (bestMatch != null && bestMatch.confidence > 0.3) { // Threshold for acceptable match
                setAttribute("selectedModel", bestMatch.modelName);
                setAttribute("found", true);
                setAttribute("confidence", String.format("%.2f", bestMatch.confidence));
                setAttribute("suggestions", bestMatch.suggestions);
                setAttribute("allModels", new JSONArray(ALL_MODELS));
                return;
            }
        }
        
        // No match found
        setAttribute("selectedModel", "");
        setAttribute("found", false);
        setAttribute("confidence", "no_match");
        
        // Provide suggestions
        JSONArray suggestions = findSuggestions(normalizedInput, caseSensitive);
        setAttribute("suggestions", suggestions);
        setAttribute("allModels", new JSONArray(ALL_MODELS));
    }
    
    /**
     * Find the best fuzzy match for the given input
     */
    private ModelMatch findBestFuzzyMatch(String input, boolean caseSensitive) {
        ModelMatch bestMatch = null;
        double bestScore = 0.0;
        
        for (Map.Entry<String, String> entry : MODEL_MAPPINGS.entrySet()) {
            String key = caseSensitive ? entry.getKey() : entry.getKey().toLowerCase();
            String modelName = entry.getValue();
            
            double score = calculateSimilarity(input, key);
            if (score > bestScore) {
                bestScore = score;
                bestMatch = new ModelMatch(modelName, score);
            }
        }
        
        // Also check against full model names
        for (String modelName : ALL_MODELS) {
            String normalizedModel = caseSensitive ? modelName : modelName.toLowerCase();
            double score = calculateSimilarity(input, normalizedModel);
            if (score > bestScore) {
                bestScore = score;
                bestMatch = new ModelMatch(modelName, score);
            }
        }
        
        return bestMatch;
    }
    
    /**
     * Calculate similarity between two strings using multiple algorithms
     */
    private double calculateSimilarity(String input, String target) {
        // Normalize both strings
        String normalizedInput = input.toLowerCase().trim();
        String normalizedTarget = target.toLowerCase().trim();
        
        // Check for exact match
        if (normalizedInput.equals(normalizedTarget)) {
            return 1.0;
        }
        
        // Check for contains
        if (normalizedTarget.contains(normalizedInput) || normalizedInput.contains(normalizedTarget)) {
            return 0.8;
        }
        
        // Check for starts with
        if (normalizedTarget.startsWith(normalizedInput) || normalizedInput.startsWith(normalizedTarget)) {
            return 0.7;
        }
        
        // Check for word matches
        String[] inputWords = normalizedInput.split("\\s+");
        String[] targetWords = normalizedTarget.split("\\s+");
        
        int matchingWords = 0;
        for (String inputWord : inputWords) {
            for (String targetWord : targetWords) {
                if (targetWord.contains(inputWord) || inputWord.contains(targetWord)) {
                    matchingWords++;
                    break;
                }
            }
        }
        
        if (matchingWords > 0) {
            return 0.5 + (0.2 * matchingWords / Math.max(inputWords.length, targetWords.length));
        }
        
        // Check for character similarity
        return calculateLevenshteinSimilarity(normalizedInput, normalizedTarget);
    }
    
    /**
     * Calculate similarity using Levenshtein distance
     */
    private double calculateLevenshteinSimilarity(String s1, String s2) {
        int distance = levenshteinDistance(s1, s2);
        int maxLength = Math.max(s1.length(), s2.length());
        if (maxLength == 0) return 1.0;
        return 1.0 - ((double) distance / maxLength);
    }
    
    /**
     * Calculate Levenshtein distance between two strings
     */
    private int levenshteinDistance(String s1, String s2) {
        int[][] dp = new int[s1.length() + 1][s2.length() + 1];
        
        for (int i = 0; i <= s1.length(); i++) {
            dp[i][0] = i;
        }
        
        for (int j = 0; j <= s2.length(); j++) {
            dp[0][j] = j;
        }
        
        for (int i = 1; i <= s1.length(); i++) {
            for (int j = 1; j <= s2.length(); j++) {
                if (s1.charAt(i - 1) == s2.charAt(j - 1)) {
                    dp[i][j] = dp[i - 1][j - 1];
                } else {
                    dp[i][j] = 1 + Math.min(dp[i - 1][j], Math.min(dp[i][j - 1], dp[i - 1][j - 1]));
                }
            }
        }
        
        return dp[s1.length()][s2.length()];
    }
    
    /**
     * Find suggestions for the given input
     */
    private JSONArray findSuggestions(String input, boolean caseSensitive) {
        JSONArray suggestions = new JSONArray();
        List<ModelSuggestion> modelSuggestions = new ArrayList<>();
        
        for (Map.Entry<String, String> entry : MODEL_MAPPINGS.entrySet()) {
            String key = caseSensitive ? entry.getKey() : entry.getKey().toLowerCase();
            String modelName = entry.getValue();
            
            double score = calculateSimilarity(input, key);
            if (score > 0.2) { // Lower threshold for suggestions
                modelSuggestions.add(new ModelSuggestion(key, modelName, score));
            }
        }
        
        // Sort by score (highest first)
        modelSuggestions.sort((a, b) -> Double.compare(b.score, a.score));
        
        // Add top 5 suggestions
        for (int i = 0; i < Math.min(5, modelSuggestions.size()); i++) {
            ModelSuggestion suggestion = modelSuggestions.get(i);
            JSONObject suggestionObj = new JSONObject()
                .put("shortName", suggestion.shortName)
                .put("fullName", suggestion.fullName)
                .put("confidence", String.format("%.2f", suggestion.score));
            suggestions.put(suggestionObj);
        }
        
        return suggestions;
    }
    
    /**
     * Get all available models
     */
    public static List<String> getAllModels() {
        return new ArrayList<>(ALL_MODELS);
    }
    
    /**
     * Get all available short names
     */
    public static List<String> getAllShortNames() {
        return new ArrayList<>(MODEL_MAPPINGS.keySet());
    }
    
    /**
     * Helper class for model matching
     */
    private static class ModelMatch {
        String modelName;
        double confidence;
        JSONArray suggestions;
        
        ModelMatch(String modelName, double confidence) {
            this.modelName = modelName;
            this.confidence = confidence;
            this.suggestions = new JSONArray();
        }
    }
    
    /**
     * Helper class for model suggestions
     */
    private static class ModelSuggestion {
        String shortName;
        String fullName;
        double score;
        
        ModelSuggestion(String shortName, String fullName, double score) {
            this.shortName = shortName;
            this.fullName = fullName;
            this.score = score;
        }
    }
} 