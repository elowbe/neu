package com.loom.graph.nodes;

import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Paths;

public class SaveNodeDocumentationNode extends Node {
    {
        nodeDescription = "Writes node documentation to a text file for one type, all types, category-grouped types, or a class-name list, returning the saved path and success status.";
    }

    
    public SaveNodeDocumentationNode(Graph graph) {
        super(graph);
        category = "DOCUMENTATION";
        
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "documentationType", IOState.INPUT, false, "all"));
        addAttribute(new Attribute(this, String.class, "className", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "savedPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = getAttributeValueAs("filePath", String.class);
        String docType = getAttributeValueAs("documentationType", String.class);
        String className = getAttributeValueAs("className", String.class);
        
        if (filePath == null || filePath.trim().isEmpty()) {
            getAttribute("error").setValue("File path cannot be empty");
            getAttribute("success").setValue(false);
            getAttribute("savedPath").setValue(null);
            return;
        }
        
        if (docType == null || docType.trim().isEmpty()) {
            docType = "all";
        }
        
        try {
            String documentation;
            String actualPath = filePath.trim();
            
            switch (docType.toLowerCase().trim()) {
                case "single":
                case "node":
                    if (className == null || className.trim().isEmpty()) {
                        getAttribute("error").setValue("Class name required for single node documentation");
                        getAttribute("success").setValue(false);
                        getAttribute("savedPath").setValue(null);
                        return;
                    }
                    documentation = NodeLoader.getNodeIODetails(className.trim());
                    if (!actualPath.toLowerCase().endsWith(".txt")) {
                        actualPath += "_" + getSimpleClassName(className) + ".txt";
                    }
                    break;
                    
                case "category":
                case "categorized":
                    documentation = NodeLoader.getAllNodeDetailsByCategory();
                    if (!actualPath.toLowerCase().endsWith(".txt")) {
                        actualPath += "_categorized.txt";
                    }
                    break;
                    
                case "list":
                    documentation = "Node List:\n==========\n\n" + String.join("\n", NodeLoader.getAllNodeClassNames(false));
                    if (!actualPath.toLowerCase().endsWith(".txt")) {
                        actualPath += "_list.txt";
                    }
                    break;
                    
                default: // "all"
                    documentation = NodeLoader.getAllNodeDetails();
                    if (!actualPath.toLowerCase().endsWith(".txt")) {
                        actualPath += "_all_nodes.txt";
                    }
                    break;
            }
            
            // Ensure directory exists
            java.io.File file = new java.io.File(actualPath);
            java.io.File parentDir = file.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs();
            }
            
            // Write to file
            try (FileWriter writer = new FileWriter(actualPath, false)) {
                writer.write(documentation);
                writer.flush();
            }
            
            getAttribute("savedPath").setValue(file.getAbsolutePath());
            getAttribute("success").setValue(true);
            getAttribute("error").setValue(null);
            
        } catch (IOException e) {
            getAttribute("error").setValue("IO Error writing file: " + e.getMessage());
            getAttribute("success").setValue(false);
            getAttribute("savedPath").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error generating documentation: " + e.getMessage());
            getAttribute("success").setValue(false);
            getAttribute("savedPath").setValue(null);
        }
    }
    
    private String getSimpleClassName(String fullClassName) {
        int lastDot = fullClassName.lastIndexOf('.');
        return (lastDot >= 0) ? fullClassName.substring(lastDot + 1) : fullClassName;
    }
} 