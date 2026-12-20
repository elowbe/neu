package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class FileCreateNode extends Node {
    {
        nodeDescription = "Creates an empty file at filePath, optionally creating missing parent directories, and returns the File plus success/message. Existing files are not truncated; the current implementation still uses createFile when overwrite is enabled.";
    }

    
    public FileCreateNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "createParentDirs", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "overwrite", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "createdFile", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("createParentDirs").setValue(true);
        getAttribute("overwrite").setValue(false);
    }

    @Override
    public void execute() {
        String filePath = (String) getAttribute("filePath").getValue();
        Boolean createParentDirs = (Boolean) getAttribute("createParentDirs").getValue();
        Boolean overwrite = (Boolean) getAttribute("overwrite").getValue();
        
        if (filePath == null || filePath.trim().isEmpty()) {
            setErrorResult("File path cannot be empty", null);
            return;
        }

        try {
            Path path = Paths.get(filePath).normalize();
            File file = path.toFile();
            
            // Check if file already exists
            if (file.exists()) {
                if (!overwrite) {
                    setErrorResult("File already exists and overwrite is set to false: " + filePath, file);
                    return;
                }
                if (!file.isFile()) {
                    setErrorResult("Path exists but is not a regular file: " + filePath, file);
                    return;
                }
            }
            
            // Create parent directories if needed
            File parentDir = file.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                if (!createParentDirs) {
                    setErrorResult("Parent directory does not exist and createParentDirs is set to false: " + parentDir.getPath(), null);
                    return;
                }
                if (!parentDir.mkdirs()) {
                    setErrorResult("Failed to create parent directories: " + parentDir.getPath(), null);
                    return;
                }
            }
            
            // Create the empty file
            Files.createFile(path);
            
            setSuccessResult("File created successfully: " + filePath, file);
            
        } catch (SecurityException e) {
            setErrorResult("Security error: No permission to create file: " + filePath, null);
        } catch (IOException e) {
            setErrorResult("Error creating file: " + e.getMessage(), null);
        } catch (Exception e) {
            setErrorResult("Unexpected error: " + e.getMessage(), null);
        }
    }
    
    private void setSuccessResult(String message, File file) {
        setAttribute("success", true);
        setAttribute("message", message);
        setAttribute("createdFile", file);
    }
    
    private void setErrorResult(String message, File file) {
        setAttribute("success", false);
        setAttribute("message", message);
        setAttribute("createdFile", file);
    }
}