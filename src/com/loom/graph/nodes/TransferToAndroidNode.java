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
@Deprecated
public class TransferToAndroidNode extends Node {
    {
        nodeDescription = "Copies a local File to destinationFolder inside an Android device mounted as a filesystem directory, optionally overwriting an existing file. Does not use ADB or directly manage MTP devices.";
    }

    
    public TransferToAndroidNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, File.class, "sourceFile", IOState.INPUT, true));
        addAttribute(new Attribute(this, File.class, "androidDevice", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "destinationFolder", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "overwriteExisting", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, File.class, "outputFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("overwriteExisting").setValue(false);
        getAttribute("destinationFolder").setValue("Download");
    }

    @Override
    public void execute() {
        File sourceFile = (File) getAttribute("sourceFile").getValue();
        File androidDevice = (File) getAttribute("androidDevice").getValue();
        String destinationFolder = (String) getAttribute("destinationFolder").getValue();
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
        
        if (androidDevice == null) {
            setError("Android device is not specified");
            return;
        }
        
        if (!androidDevice.exists() || !androidDevice.isDirectory()) {
            setError("Android device path is invalid: " + androidDevice.getAbsolutePath());
            return;
        }
        
        if (destinationFolder == null || destinationFolder.trim().isEmpty()) {
            destinationFolder = "Download"; // Default to Download folder
        }
        
        if (overwriteExisting == null) {
            overwriteExisting = false;
        }
        
        // Create destination directory path
        File destinationDir = new File(androidDevice, destinationFolder);
        
        // Ensure the destination directory exists
        if (!destinationDir.exists()) {
            boolean created = destinationDir.mkdirs();
            if (!created) {
                setError("Failed to create destination directory on device: " + destinationDir.getAbsolutePath());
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
            
            // Copy the file (don't move, since we're transferring to a different device)
            Files.copy(sourcePath, destinationPath, options);
            
            // Set the output value
            getAttribute("outputFile").setValue(destinationFile);
            getAttribute("error").setValue(null);
            
        } catch (IOException e) {
            setError("Error transferring file to Android device: " + e.getMessage());
        }
    }
    
    private void setError(String errorMessage) {
        getAttribute("outputFile").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}