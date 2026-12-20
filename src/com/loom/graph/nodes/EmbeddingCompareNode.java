package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;

public class EmbeddingCompareNode extends Node {
    {
        nodeDescription = "Compares equal-length numeric embeddings using cosine similarity, inverse Euclidean distance, or dot product and clamps the result to zero through one; invalid embeddings return zero.";
    }

    
    public EmbeddingCompareNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "embedding1", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "embedding2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "similarity", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "method", IOState.INPUT, false));
        
        // Set default method to cosine similarity
        Attribute methodAttr = new Attribute(this, String.class, "method", IOState.INPUT, false);
        methodAttr.setValue("cosine");
        addAttribute(methodAttr);
    }

    @Override
    public void execute() {
        Object emb1Obj = getAttribute("embedding1").getValue();
        Object emb2Obj = getAttribute("embedding2").getValue();
        String method = (String) getAttribute("method").getValue();
        
        if (method == null) {
            method = "cosine";
        }
        
        try {
            // Convert embeddings to double arrays
            double[] embedding1 = convertToDoubleArray(emb1Obj);
            double[] embedding2 = convertToDoubleArray(emb2Obj);
            
            if (embedding1 == null || embedding2 == null) {
                setAttribute("similarity", 0.0);
                return;
            }
            
            // Check if embeddings have the same length
            if (embedding1.length != embedding2.length) {
                setAttribute("similarity", 0.0);
                return;
            }
            
            double similarity = 0.0;
            
            switch (method.toLowerCase()) {
                case "cosine":
                    similarity = cosineSimilarity(embedding1, embedding2);
                    break;
                case "euclidean":
                    similarity = euclideanSimilarity(embedding1, embedding2);
                    break;
                case "dot":
                    similarity = dotProductSimilarity(embedding1, embedding2);
                    break;
                default:
                    similarity = cosineSimilarity(embedding1, embedding2);
                    break;
            }
            
            // Ensure similarity is between 0 and 1
            similarity = Math.max(0.0, Math.min(1.0, similarity));
            
            setAttribute("similarity", similarity);
            
        } catch (Exception e) {
            System.err.println("Error comparing embeddings: " + e.getMessage());
            setAttribute("similarity", 0.0);
        }
    }
    
    /**
     * Converts various input types to a double array
     */
    private double[] convertToDoubleArray(Object obj) {
        if (obj == null) {
            return null;
        }
        
        if (obj instanceof double[]) {
            return (double[]) obj;
        }
        
        if (obj instanceof float[]) {
            float[] floatArray = (float[]) obj;
            double[] doubleArray = new double[floatArray.length];
            for (int i = 0; i < floatArray.length; i++) {
                doubleArray[i] = floatArray[i];
            }
            return doubleArray;
        }
        
        if (obj instanceof int[]) {
            int[] intArray = (int[]) obj;
            double[] doubleArray = new double[intArray.length];
            for (int i = 0; i < intArray.length; i++) {
                doubleArray[i] = intArray[i];
            }
            return doubleArray;
        }
        
        if (obj instanceof JSONArray) {
            JSONArray jsonArray = (JSONArray) obj;
            double[] doubleArray = new double[jsonArray.length()];
            for (int i = 0; i < jsonArray.length(); i++) {
                Object item = jsonArray.get(i);
                if (item instanceof Number) {
                    doubleArray[i] = ((Number) item).doubleValue();
                } else if (item instanceof String) {
                    try {
                        doubleArray[i] = Double.parseDouble((String) item);
                    } catch (NumberFormatException e) {
                        doubleArray[i] = 0.0;
                    }
                } else {
                    doubleArray[i] = 0.0;
                }
            }
            return doubleArray;
        }
        
        if (obj instanceof List) {
            List<?> list = (List<?>) obj;
            double[] doubleArray = new double[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Object item = list.get(i);
                if (item instanceof Number) {
                    doubleArray[i] = ((Number) item).doubleValue();
                } else {
                    doubleArray[i] = 0.0;
                }
            }
            return doubleArray;
        }
        
        if (obj instanceof ArrayList) {
            ArrayList<?> arrayList = (ArrayList<?>) obj;
            double[] doubleArray = new double[arrayList.size()];
            for (int i = 0; i < arrayList.size(); i++) {
                Object item = arrayList.get(i);
                if (item instanceof Number) {
                    doubleArray[i] = ((Number) item).doubleValue();
                } else {
                    doubleArray[i] = 0.0;
                }
            }
            return doubleArray;
        }
        
        // Try to parse as string (JSON array)
        if (obj instanceof String) {
            try {
                JSONArray jsonArray = new JSONArray((String) obj);
                double[] doubleArray = new double[jsonArray.length()];
                for (int i = 0; i < jsonArray.length(); i++) {
                    Object item = jsonArray.get(i);
                    if (item instanceof Number) {
                        doubleArray[i] = ((Number) item).doubleValue();
                    } else if (item instanceof String) {
                        try {
                            doubleArray[i] = Double.parseDouble((String) item);
                        } catch (NumberFormatException e) {
                            doubleArray[i] = 0.0;
                        }
                    } else {
                        doubleArray[i] = 0.0;
                    }
                }
                return doubleArray;
            } catch (Exception e) {
                // If parsing fails, return null
                return null;
            }
        }
        
        return null;
    }
    
    /**
     * Calculates cosine similarity between two vectors
     * Returns a value between -1 and 1, where 1 means identical
     */
    private double cosineSimilarity(double[] vec1, double[] vec2) {
        double dotProduct = 0.0;
        double norm1 = 0.0;
        double norm2 = 0.0;
        
        for (int i = 0; i < vec1.length; i++) {
            dotProduct += vec1[i] * vec2[i];
            norm1 += vec1[i] * vec1[i];
            norm2 += vec2[i] * vec2[i];
        }
        
        norm1 = Math.sqrt(norm1);
        norm2 = Math.sqrt(norm2);
        
        if (norm1 == 0.0 || norm2 == 0.0) {
            return 0.0;
        }
        
        return dotProduct / (norm1 * norm2);
    }
    
    /**
     * Calculates Euclidean distance-based similarity
     * Returns a value between 0 and 1, where 1 means identical
     */
    private double euclideanSimilarity(double[] vec1, double[] vec2) {
        double sumSquaredDiff = 0.0;
        
        for (int i = 0; i < vec1.length; i++) {
            double diff = vec1[i] - vec2[i];
            sumSquaredDiff += diff * diff;
        }
        
        double distance = Math.sqrt(sumSquaredDiff);
        
        // Convert distance to similarity (1 / (1 + distance))
        // This ensures similarity is between 0 and 1
        return 1.0 / (1.0 + distance);
    }
    
    /**
     * Calculates normalized dot product similarity
     * Returns a value between 0 and 1
     */
    private double dotProductSimilarity(double[] vec1, double[] vec2) {
        double dotProduct = 0.0;
        double norm1 = 0.0;
        double norm2 = 0.0;
        
        for (int i = 0; i < vec1.length; i++) {
            dotProduct += vec1[i] * vec2[i];
            norm1 += vec1[i] * vec1[i];
            norm2 += vec2[i] * vec2[i];
        }
        
        norm1 = Math.sqrt(norm1);
        norm2 = Math.sqrt(norm2);
        
        if (norm1 == 0.0 || norm2 == 0.0) {
            return 0.0;
        }
        
        // Normalize dot product to [0, 1] range
        double normalizedDot = dotProduct / (norm1 * norm2);
        return (normalizedDot + 1.0) / 2.0; // Convert from [-1, 1] to [0, 1]
    }
}
