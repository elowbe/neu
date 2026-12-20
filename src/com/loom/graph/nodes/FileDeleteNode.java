package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public class FileDeleteNode extends Node {
    {
        nodeDescription = "Deletes a file or empty directory. With recursive=true, deletes a directory and all descendants; returns success and a message.";
    }

    
    public FileDeleteNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "recursive", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("recursive").setValue(false);
    }

    @Override
    public void execute() {
        String filePath = (String) getAttribute("filePath").getValue();
        Boolean recursive = (Boolean) getAttribute("recursive").getValue();
        
        if (filePath == null || filePath.trim().isEmpty()) {
            setErrorResult("File path cannot be empty");
            return;
        }

        try {
            File file = new File(filePath);
            Path path = file.toPath();
            
            // Check if file exists
            if (!file.exists()) {
                setErrorResult("File does not exist: " + filePath);
                return;
            }
            
            // Handle directory deletion
            if (file.isDirectory()) {
                if (!recursive) {
                    if (Files.list(path).findFirst().isPresent()) {
                        setErrorResult("Directory is not empty. Set 'recursive' to true to delete non-empty directories");
                        return;
                    }
                } else {
                    // Delete directory contents recursively
                    Files.walk(path)
                        .sorted((p1, p2) -> -p1.compareTo(p2)) // Reverse order to delete contents before directories
                        .forEach(p -> {
                            try {
                                Files.delete(p);
                            } catch (Exception e) {
                                throw new RuntimeException("Failed to delete: " + p, e);
                            }
                        });
                    setSuccessResult("Directory and its contents deleted successfully: " + filePath);
                    return;
                }
            }
            
            // Delete single file or empty directory
            Files.delete(path);
            setSuccessResult("File deleted successfully: " + filePath);
            
        } catch (SecurityException e) {
            setErrorResult("Security error: No permission to delete file: " + filePath);
        } catch (Exception e) {
            setErrorResult("Error deleting file: " + e.getMessage());
        }
    }
    
    private void setSuccessResult(String message) {
        setAttribute("success", true);
        setAttribute("message", message);
    }
    
    private void setErrorResult(String message) {
        setAttribute("success", false);
        setAttribute("message", message);
    }
}