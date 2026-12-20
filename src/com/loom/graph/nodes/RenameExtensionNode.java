package com.loom.graph.nodes;

import java.io.File;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RenameExtensionNode extends Node {
    {
        nodeDescription = "Builds a new filename by inserting newSuffix immediately before the existing extension; despite the name, it neither changes the extension nor renames the file on disk.";
    }

    public RenameExtensionNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "newSuffix", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "newFilePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = getAttributeValueAs("filePath", String.class);
        String newSuffix = getAttributeValueAs("newSuffix", String.class);

        // Validate inputs
        if (filePath == null || filePath.trim().isEmpty()) {
            setError("Input file path must be provided");
            return;
        }
        
        if (newSuffix == null || newSuffix.trim().isEmpty()) {
            setError("New suffix must be provided");
            return;
        }

        try {
            File file = new File(filePath);
            String originalName = file.getName();
            
            // Find the last dot in the filename
            int lastDotIndex = originalName.lastIndexOf('.');
            if (lastDotIndex == -1) {
                setError("Input file has no extension");
                return;
            }
            
            // Get the name without extension
            String nameWithoutExtension = originalName.substring(0, lastDotIndex);
            
            // Get the extension
            String extension = originalName.substring(lastDotIndex); // includes the dot
            
            // Create new filename
            String newName = nameWithoutExtension + newSuffix + extension;
            
            // Combine with parent directory path if exists
            String parentPath = file.getParent();
            String newFilePath = parentPath != null ? 
                new File(parentPath, newName).getPath() : 
                newName;
            
            // Set output
            getAttribute("newFilePath").setValue(newFilePath);
            getAttribute("error").setValue(null);
            
        } catch (Exception e) {
            setError("Error renaming file: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("newFilePath").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}