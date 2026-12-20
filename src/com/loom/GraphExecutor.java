package com.loom;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;

import com.jinteractive.main.FileUtil;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;

/**
 * GraphExecutor is a simple utility class for loading and executing Loom graphs.
 * It provides an easy interface for setting inputs, executing graphs, and retrieving outputs.
 */
public class GraphExecutor {
    
    private Graph graph;
    
    /**
     * Private constructor. Use static factory methods to create instances.
     */
    private GraphExecutor(Graph graph) {
        this.graph = graph;
    }
    
    /**
     * Creates a GraphExecutor from a JSON file.
     */
    public static GraphExecutor fromFile(String filePath) throws IOException {
        String content = FileUtil.readInternalFile(filePath);
        return fromJSON(content);
    }
    
    /**
     * Creates a GraphExecutor from a JSON string.
     */
    public static GraphExecutor fromJSON(String jsonString) {
        try {
            JSONObject jsonObj = new JSONObject(jsonString);
            Graph graph = Graph.fromJSON(jsonObj);
            return new GraphExecutor(graph);
        } catch (Exception e) {
             throw new IllegalArgumentException("Invalid JSON format: " + e.getMessage(), e);
        }
    }
    
    /**
     * Creates a GraphExecutor from an existing Graph object.
     */
    public static GraphExecutor fromGraph(Graph graph) {
        return new GraphExecutor(graph);
    }
    
    /**
     * Sets an input value for the graph.
     */
    public void setInput(String inputName, Object value) {
        for (Node node : graph.getNodeList()) {
            if (node instanceof ModuleInputNode) {
                ModuleInputNode inputNode = (ModuleInputNode) node;
                if (inputNode.label.equals(inputName)) {
                    inputNode.properties.put("quick_value", value);
                    break;
                }
            }
        }
    }
    
    /**
     * Sets a run-context value for the graph and every module inside it. Pass null
     * to remove it. See {@link Graph#runContext}.
     */
    public void setRunContext(String key, Object value) {
        if (value == null) {
            graph.runContext.remove(key);
        } else {
            graph.runContext.put(key, value);
        }
    }

    /**
     * Sets multiple input values at once.
     */
    public void setInputs(Map<String, Object> inputs) {
        for (Map.Entry<String, Object> entry : inputs.entrySet()) {
            setInput(entry.getKey(), entry.getValue());
        }
    }
    
    /**
     * Retrieves an output value from the graph.
     */
    public Object getOutput(String outputName) {
        for (Node node : graph.getNodeList()) {
            if (node instanceof ModuleOutputNode) {
                ModuleOutputNode outputNode = (ModuleOutputNode) node;
                if (outputNode.label.equals(outputName)) {
                    return outputNode.getAttribute("value").getValue();
                }
            }
        }
        return null;
    }
    
    /**
     * Retrieves all available outputs from the graph.
     */
    public Map<String, Object> getAllOutputs() {
        Map<String, Object> outputs = new HashMap<>();
        
        for (Node node : graph.getNodeList()) {
            if (node instanceof ModuleOutputNode) {
                ModuleOutputNode outputNode = (ModuleOutputNode) node;
                outputs.put(outputNode.label, outputNode.getAttribute("value").getValue());
            }
        }
        
        return outputs;
    }
    
    /**
     * Executes the graph.
     */
    public void execute() {
        graph.execute();
    }
    
    /**
     * Resets the graph to its initial state.
     */
    public void reset() {
        graph.reset();
    }
    
    /**
     * Gets a list of all available input names for this graph.
     */
    public List<String> getInputNames() {
        List<String> inputNames = new ArrayList<>();
        
        for (Node node : graph.getNodeList()) {
            if (node instanceof ModuleInputNode) {
                ModuleInputNode inputNode = (ModuleInputNode) node;
                inputNames.add(inputNode.label);
            }
        }
        
        return inputNames;
    }
    
    /**
     * Gets a list of all available output names for this graph.
     */
    public List<String> getOutputNames() {
        List<String> outputNames = new ArrayList<>();
        
        for (Node node : graph.getNodeList()) {
            if (node instanceof ModuleOutputNode) {
                ModuleOutputNode outputNode = (ModuleOutputNode) node;
                outputNames.add(outputNode.label);
            }
        }
        
        return outputNames;
    }
    
    /**
     * Gets the underlying Graph object.
     */
    public Graph getGraph() {
        return graph;
    }
} 