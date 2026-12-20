package com.loom.graph.nodes;

import java.io.File;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FilePathExtensionChangeNode extends BaseMacroNode {
    {
        nodeDescription = "Builds a new path and File object with a replaced filename extension and returns the original extension. Changes the path representation only; does not rename or convert the file.";
    }

    public FilePathExtensionChangeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "newExtension", IOState.INPUT, true));
        
        addAttribute(new Attribute(this, String.class, "newFilePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "newFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "originalExtension", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            Object input = getAttribute("input").getValue();
            String newExtension = getAttributeValueAs("newExtension", String.class);
            
            // Validate new extension
            if (newExtension == null || newExtension.trim().isEmpty()) {
                setError("New extension must be provided");
                return;
            }
            
            // Get file path from input
            String filePath = getFilePathFromInput(input);
            if (filePath == null) {
                setError("Invalid input: must be a file path string or File object");
                return;
            }
            
            // Process the file path
            File originalFile = new File(filePath);
            String fileName = originalFile.getName();
            
            // Extract current extension and base name
            String originalExtension = "";
            String baseName = fileName;
            
            int lastDotIndex = fileName.lastIndexOf('.');
            if (lastDotIndex > 0 && lastDotIndex < fileName.length() - 1) {
                originalExtension = fileName.substring(lastDotIndex + 1); // without dot
                baseName = fileName.substring(0, lastDotIndex);
            } else if (lastDotIndex == fileName.length() - 1) {
                // File ends with a dot
                baseName = fileName.substring(0, lastDotIndex);
            }
            
            // Clean up new extension (remove leading dot if present)
            String cleanNewExtension = newExtension.trim();
            if (cleanNewExtension.startsWith(".")) {
                cleanNewExtension = cleanNewExtension.substring(1);
            }
            
            // Create new filename
            String newFileName = cleanNewExtension.isEmpty() ? 
                baseName : 
                baseName + "." + cleanNewExtension;
            
            // Create new file path
            String parentPath = originalFile.getParent();
            String newFilePath = parentPath != null ? 
                new File(parentPath, newFileName).getPath() : 
                newFileName;
            
            File newFile = new File(newFilePath);
            
            // Set outputs
            getAttribute("newFilePath").setValue(newFilePath);
            getAttribute("newFile").setValue(newFile);
            getAttribute("originalExtension").setValue(originalExtension);
            getAttribute("error").setValue(null);
            
        } catch (Exception e) {
            setError("Error changing file extension: " + e.getMessage());
        }
    }
    
    private String getFilePathFromInput(Object input) {
        if (input instanceof File) {
            return ((File) input).getPath();
        } else if (input instanceof String) {
            String path = input.toString().trim();
            return path.isEmpty() ? null : path;
        } else if (input != null) {
            // Try to convert other objects to string
            String path = input.toString().trim();
            return path.isEmpty() ? null : path;
        }
        return null;
    }
    
    private void setError(String errorMessage) {
        getAttribute("newFilePath").setValue(null);
        getAttribute("newFile").setValue(null);
        getAttribute("originalExtension").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
} 