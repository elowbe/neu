package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class RenameFileNode extends BaseMacroNode {
    {
        nodeDescription = "Renames an existing regular file to newName in the same directory, refusing an existing destination, and returns the new path/File plus success status.";
    }

    public RenameFileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "oldPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "newName", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "newPath", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, File.class, "newFile", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String oldPath = (String) getAttribute("oldPath").getValue();
        String newName = (String) getAttribute("newName").getValue();
        
        // Check for null or empty inputs
        if (oldPath == null || oldPath.trim().isEmpty()) {
            setResult(false, "Error: Old path is null or empty");
            return;
        }
        
        if (newName == null || newName.trim().isEmpty()) {
            setResult(false, "Error: New name is null or empty");
            return;
        }
        
        File oldFile = new File(oldPath);
        
        // Check if source file exists
        if (!oldFile.exists()) {
            setResult(false, "Error: Source file does not exist: " + oldPath);
            return;
        }
        
        // Check if source is actually a file (not a directory)
        if (!oldFile.isFile()) {
            setResult(false, "Error: Source is not a file (might be a directory): " + oldPath);
            return;
        }
        
        // Get parent directory
        File parentDir = oldFile.getParentFile();
        if (parentDir == null) {
            setResult(false, "Error: Could not determine parent directory of: " + oldPath);
            return;
        }
        
        // Create new file object
        File newFile = new File(parentDir, newName);
        
        // Check if target file already exists
        if (newFile.exists()) {
            setResult(false, "Error: Target file already exists: " + newFile.getAbsolutePath());
            return;
        }
        
        // Check if we have write permission in the directory
        if (!parentDir.canWrite()) {
            setResult(false, "Error: No write permission in directory: " + parentDir.getAbsolutePath());
            return;
        }
        
        // Check if the file is readable (might be locked)
        if (!oldFile.canRead()) {
            setResult(false, "Error: Cannot read source file (might be locked): " + oldPath);
            return;
        }
        
        // Attempt to rename using File.renameTo()
        boolean renameSuccess = oldFile.renameTo(newFile);
        
        if (renameSuccess) {
            setResult(true, "File renamed successfully: " + newFile.getPath());
            setAttribute("newPath", newFile.getAbsolutePath());
            setAttribute("newFile", newFile);
        } else {
            // If renameTo fails, try using Files.move as alternative
            try {
                Path sourcePath = oldFile.toPath();
                Path targetPath = newFile.toPath();
                Files.move(sourcePath, targetPath, StandardCopyOption.ATOMIC_MOVE);
                
                setResult(true, "File renamed successfully using Files.move: " + newFile.getPath());
                setAttribute("newPath", newFile.getAbsolutePath());
                setAttribute("newFile", newFile);
            } catch (IOException e) {
                // Provide detailed error information
                String errorDetails = String.format(
                    "Failed to rename file. Details:\n" +
                    "- Source: %s\n" +
                    "- Target: %s\n" +
                    "- Source exists: %s\n" +
                    "- Source is file: %s\n" +
                    "- Source readable: %s\n" +
                    "- Target exists: %s\n" +
                    "- Parent writable: %s\n" +
                    "- Error: %s\n" +
                    "- Cause: %s",
                    oldPath,
                    newFile.getAbsolutePath(),
                    oldFile.exists(),
                    oldFile.isFile(),
                    oldFile.canRead(),
                    newFile.exists(),
                    parentDir.canWrite(),
                    e.getMessage(),
                    e.getCause() != null ? e.getCause().getMessage() : "none"
                );
                
                setResult(false, errorDetails);
            }
        }
    }
}