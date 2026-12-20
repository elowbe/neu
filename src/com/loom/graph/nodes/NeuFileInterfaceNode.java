package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import java.io.File;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.FileLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node that analyzes a .neu file and extracts its interface from ModuleInputNode and ModuleOutputNode.
 * Only extracts module-level inputs and outputs, not individual node terminals.
 * 
 * Inputs:
 * - filePath: Path to the .neu file (required)
 * 
 * Outputs:
 * - interface: JSON object containing:
 *   - inputs: Array of input objects from ModuleInputNode with name, type, default, and required fields
 *   - outputs: Array of output objects from ModuleOutputNode with name and type fields
 *   Returns empty arrays if no ModuleInputNode or ModuleOutputNode are found.
 * - status: Status message
 */
public class NeuFileInterfaceNode extends Node {
    {
        nodeDescription = "Reads a .neu graph file, searching the supplied path and application tools/projects directories, and returns its module input/output interface metadata without executing the graph.";
    }

    
    public NeuFileInterfaceNode(Graph graph) {
        super(graph);
        
        // Input: Path to the .neu file
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        
        // Output: JSON object containing inputs and outputs
        addAttribute(new Attribute(this, Object.class, "interface", IOState.OUTPUT, false));
        
        // Output: Status message
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            // Get file path
            Object filePathValue = getAttribute("filePath").getValue();
            if (filePathValue == null || filePathValue.toString().trim().isEmpty()) {
                getAttribute("interface").setValue(new JSONObject());
                getAttribute("status").setValue("Error: File path is required");
                return;
            }
            
            String filePath = filePathValue.toString().trim();
            
            // Clean up quotes if present
            filePath = filePath.replace("\"", "").replace("'", "").trim();
            
            // Ensure .neu extension
            if (!filePath.toLowerCase().endsWith(".neu")) {
                filePath += ".neu";
            }
            
            File neuFile = new File(filePath);
            
            // Try relative path from tools directory if absolute path doesn't exist
            if (!neuFile.exists()) {
                neuFile = AppDirs.path("tools", filePath);
            }
            
            // Try relative path from projects directory
            if (!neuFile.exists()) {
                neuFile = AppDirs.path("projects", filePath);
            }
            
            // Try just the filename in tools directory
            if (!neuFile.exists() && !filePath.contains(File.separator) && !filePath.contains("/")) {
                String fileName = filePath;
                if (fileName.toLowerCase().endsWith(".neu")) {
                    fileName = fileName.substring(0, fileName.length() - 4);
                }
                neuFile = AppDirs.path("tools", fileName + ".neu");
            }
            
            if (!neuFile.exists()) {
                getAttribute("interface").setValue(new JSONObject());
                getAttribute("status").setValue("Error: File not found: " + filePath);
                return;
            }
            
            if (!neuFile.isFile()) {
                getAttribute("interface").setValue(new JSONObject());
                getAttribute("status").setValue("Error: Path is not a file: " + neuFile.getAbsolutePath());
                return;
            }
            
            // Load and parse the .neu file
            String content;
            try {
                content = FileLoader.loadExternalFile(neuFile.getAbsolutePath());
            } catch (Exception e) {
                getAttribute("interface").setValue(new JSONObject());
                getAttribute("status").setValue("Error: Failed to load file: " + e.getMessage());
                return;
            }
            
            // Parse JSON
            JSONObject graphJson;
            try {
                graphJson = new JSONObject(content);
            } catch (Exception e) {
                getAttribute("interface").setValue(new JSONObject());
                getAttribute("status").setValue("Error: Failed to parse JSON: " + e.getMessage());
                return;
            }
            
            // Extract interface information
            JSONObject interfaceObj = extractInterface(graphJson);
            
            getAttribute("interface").setValue(interfaceObj);
            getAttribute("status").setValue("Successfully analyzed: " + neuFile.getName());
            
        } catch (Exception e) {
            getAttribute("interface").setValue(new JSONObject());
            getAttribute("status").setValue("Error: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * Extracts inputs and outputs from the graph JSON.
     * Only looks for ModuleInputNode and ModuleOutputNode.
     * Returns empty arrays if no module nodes are found.
     */
    private JSONObject extractInterface(JSONObject graphJson) {
        JSONObject interfaceObj = new JSONObject();
        JSONArray inputs = new JSONArray();
        JSONArray outputs = new JSONArray();
        
        if (!graphJson.has("nodes")) {
            interfaceObj.put("inputs", inputs);
            interfaceObj.put("outputs", outputs);
            return interfaceObj;
        }
        
        JSONArray nodes = graphJson.getJSONArray("nodes");
        
        // Look for ModuleInputNode and ModuleOutputNode
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject node = nodes.getJSONObject(i);
            String className = node.optString("class", "");
            
            if (className.equals("com.loom.graph.nodes.ModuleInputNode")) {
                JSONObject properties = node.optJSONObject("properties");
                if (properties != null) {
                    String label = properties.optString("label", "");
                    String type = properties.optString("type", "java.lang.Object");
                    
                    // Check for default value in properties
                    Object defaultValue = null;
                    if (properties.has("quick_value")) {
                        defaultValue = properties.get("quick_value");
                    } else if (properties.has("value")) {
                        defaultValue = properties.get("value");
                    }
                    
                    JSONObject input = new JSONObject();
                    input.put("name", label);
                    input.put("type", type);
                    input.put("required", false); // ModuleInputNode inputs are typically optional
                    if (defaultValue != null) {
                        input.put("default", defaultValue);
                    }
                    inputs.put(input);
                }
            }
            
            if (className.equals("com.loom.graph.nodes.ModuleOutputNode")) {
                JSONObject properties = node.optJSONObject("properties");
                if (properties != null) {
                    String label = properties.optString("label", "");
                    String type = properties.optString("type", "java.lang.Object");
                    
                    JSONObject output = new JSONObject();
                    output.put("name", label);
                    output.put("type", type);
                    outputs.put(output);
                }
            }
        }
        
        interfaceObj.put("inputs", inputs);
        interfaceObj.put("outputs", outputs);
        
        return interfaceObj;
    }
}

