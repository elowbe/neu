package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class MoveFileNode extends Node {
    {
        nodeDescription = "Moves sourceFile into destinationDir, creating the destination directory when needed and optionally replacing an existing file with the same name; returns the moved File.";
    }

    
    public MoveFileNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, File.class, "sourceFile", IOState.INPUT, true));
        addAttribute(new Attribute(this, File.class, "destinationDir", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "overwriteExisting", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, File.class, "outputFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("overwriteExisting").setValue(false);
    }

    @Override
    public void execute() {
        File sourceFile = (File) getAttribute("sourceFile").getValue();
        File destinationDir = (File) getAttribute("destinationDir").getValue();
        Boolean overwriteExisting = (Boolean) getAttribute("overwriteExisting").getValue();
        
        // Input validation
        if (sourceFile == null) {
            setError("Source file is not specified");
            return;
        }
        
        if (!sourceFile.exists()) {
            setError("Source file does not exist: " + sourceFile.getAbsolutePath());
            return;
        }
        
        if (destinationDir == null) {
            setError("Destination directory is not specified");
            return;
        }
        
        if (overwriteExisting == null) {
            overwriteExisting = false;
        }
        
        // Ensure the destination directory exists
        if (!destinationDir.exists()) {
            boolean created = destinationDir.mkdirs();
            if (!created) {
                setError("Failed to create destination directory: " + destinationDir.getAbsolutePath());
                return;
            }
        }
        
        // Create destination file with same name as source file
        File destinationFile = new File(destinationDir, sourceFile.getName());
        
        try {
            // Get paths for both files
            Path sourcePath = sourceFile.toPath();
            Path destinationPath = destinationFile.toPath();
            
            // Set copy options
            StandardCopyOption[] options = overwriteExisting ? 
                new StandardCopyOption[] { StandardCopyOption.REPLACE_EXISTING } :
                new StandardCopyOption[] {};
            
            // Check if destination already exists and overwrite is not allowed
            if (destinationFile.exists() && !overwriteExisting) {
                setError("Destination file already exists and overwrite is not enabled: " + destinationFile.getAbsolutePath());
                return;
            }
            
            // If source and destination are the same file, skip the move operation
            if (sourceFile.getAbsolutePath().equals(destinationFile.getAbsolutePath())) {
                getAttribute("outputFile").setValue(sourceFile);
                getAttribute("error").setValue(null);
                return;
            }
            
            // Move the file
            Files.move(sourcePath, destinationPath, options);
            
            // Set the output value
            getAttribute("outputFile").setValue(destinationFile);
            getAttribute("error").setValue(null);
            
        } catch (IOException e) {
            setError("Error moving file: " + e.getMessage());
        }
    }
    
    private void setError(String errorMessage) {
        getAttribute("outputFile").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}