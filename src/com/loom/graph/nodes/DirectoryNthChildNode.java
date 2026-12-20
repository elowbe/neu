package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class DirectoryNthChildNode extends BaseMacroNode {
    {
        nodeDescription = "Selects a zero-based child from a directory after extension/directory filtering and case-insensitive name sorting. Returns the File, name, absolute path, existence/directory flags, and total matching count.";
    }

    public DirectoryNthChildNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "index", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "fileExtensions", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "includeDirectories", IOState.INPUT, false));
        
        addAttribute(new Attribute(this, File.class, "file", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "fileName", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isDirectory", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "exists", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "totalCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String directoryPath = getAttribute("directoryPath").getValue().toString();
            Integer index = getAttributeValueAs("index", Number.class).intValue();
            String extensionsStr = getAttributeValueAs("fileExtensions", String.class);
            Boolean includeDirectories = getAttributeValueAs("includeDirectories", Boolean.class);
            
            // Default values
            if (includeDirectories == null) {
                includeDirectories = false;
            }
            
            // Validate directory
            File directory = new File(directoryPath);
            if (!directory.exists() || !directory.isDirectory()) {
                setError("Invalid directory path: " + directoryPath);
                return;
            }
            
            // Get all files in directory
            File[] allFiles = directory.listFiles();
            if (allFiles == null) {
                setError("Cannot read directory contents: " + directoryPath);
                return;
            }
            
            // Filter files based on extensions and directory inclusion
            List<File> filteredFiles = filterFiles(allFiles, extensionsStr, includeDirectories);
            
            // Sort alphabetically for consistent ordering
            Collections.sort(filteredFiles, (f1, f2) -> f1.getName().compareToIgnoreCase(f2.getName()));
            
            // Set the total count of filtered files
            getAttribute("totalCount").setValue(filteredFiles.size());
            
            // Validate index
            if (index < 0 || index >= filteredFiles.size()) {
                setError("Index " + index + " out of bounds. Directory has " + filteredFiles.size() + " matching files.");
                return;
            }
            
            // Get the nth file
            File targetFile = filteredFiles.get(index);
            
            // Set output values
            getAttribute("file").setValue(targetFile);
            getAttribute("fileName").setValue(targetFile.getName());
            getAttribute("filePath").setValue(targetFile.getAbsolutePath());
            getAttribute("isDirectory").setValue(targetFile.isDirectory());
            getAttribute("exists").setValue(targetFile.exists());
            getAttribute("error").setValue(null);
            
        } catch (Exception e) {
            setError("Error executing DirectoryNthChildNode: " + e.getMessage());
        }
    }
    
    private List<File> filterFiles(File[] allFiles, String extensionsStr, boolean includeDirectories) {
        List<File> result = new ArrayList<>();
        
        // Parse extensions
        Set<String> allowedExtensions = parseExtensions(extensionsStr);
        
        for (File file : allFiles) {
            // Include directories if specified
            if (file.isDirectory() && includeDirectories) {
                result.add(file);
                continue;
            }
            
            // Skip directories if not including them
            if (file.isDirectory()) {
                continue;
            }
            
            // If no extensions specified, include all files
            if (allowedExtensions.isEmpty()) {
                result.add(file);
                continue;
            }
            
            // Check if file has allowed extension
            String fileName = file.getName().toLowerCase();
            boolean hasAllowedExtension = allowedExtensions.stream()
                .anyMatch(ext -> fileName.endsWith(ext.toLowerCase()));
            
            if (hasAllowedExtension) {
                result.add(file);
            }
        }
        
        return result;
    }
    
    private Set<String> parseExtensions(String extensionsStr) {
        Set<String> extensions = new HashSet<>();
        
        if (extensionsStr == null || extensionsStr.trim().isEmpty()) {
            return extensions; // Return empty set if no extensions specified
        }
        
        // Split by comma and process each extension
        String[] extensionArray = extensionsStr.split(",");
        for (String ext : extensionArray) {
            ext = ext.trim();
            if (!ext.isEmpty()) {
                // Add dot if not present
                if (!ext.startsWith(".")) {
                    ext = "." + ext;
                }
                extensions.add(ext);
            }
        }
        
        return extensions;
    }
    
    private void setError(String errorMessage) {
        getAttribute("file").setValue(null);
        getAttribute("fileName").setValue(null);
        getAttribute("filePath").setValue(null);
        getAttribute("isDirectory").setValue(false);
        getAttribute("exists").setValue(false);
        getAttribute("totalCount").setValue(0);
        getAttribute("error").setValue(errorMessage);
    }
} 