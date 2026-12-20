package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

public class FileIsDirectoryNode extends Node {
    {
        nodeDescription = "Checks whether filePath exists and is a directory, returning the Boolean result, normalized File object, and an explanatory message.";
    }

    
    public FileIsDirectoryNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, Boolean.class, "isDirectory", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "fileObj", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = (String) getAttribute("filePath").getValue();
        
        if (filePath == null || filePath.trim().isEmpty()) {
            setResult(false, "File path cannot be empty", null);
            return;
        }

        try {
            // Normalize the path
            Path path = Paths.get(filePath).normalize();
            File file = path.toFile();
            
            // Check if path exists and is a directory
            boolean isDir = file.exists() && file.isDirectory();
            
            String message = isDir 
                ? "Path is a directory: " + filePath
                : file.exists() 
                    ? "Path exists but is not a directory: " + filePath
                    : "Path does not exist: " + filePath;
            
            setResult(isDir, message, file);
            
        } catch (SecurityException e) {
            setResult(false, "Security error: No permission to access path: " + filePath, null);
        } catch (Exception e) {
            setResult(false, "Unexpected error: " + e.getMessage(), null);
        }
    }
    
    private void setResult(boolean isDirectory, String message, File file) {
        setAttribute("isDirectory", isDirectory);
        setAttribute("message", message);
        setAttribute("fileObj", file);
    }
}