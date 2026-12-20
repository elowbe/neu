package com.loom.graph.nodes;

import com.loom.LoomSettings;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

public class FileNode extends Node {
    {
        nodeDescription = "Combines directory and fileName into an absolute normalized File path, resolving relative paths against Loom's configured user directory; returns the File, full path, and existence flag without creating it.";
    }


    public FileNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "fileName", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, File.class, "fileObj", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "fullPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "exists", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        // Get input values
        String directory = getAttribute("directory").getValue().toString();
        String fileName = getAttribute("fileName").getValue().toString();
        
        // Clean up input strings
        directory = directory.replace("\"", "").replace("'", "");
        fileName = fileName.replace("\"", "").replace("'", "");
        
        // Normalize directory path separators
        directory = directory.replace("\\", "/");
        if (!directory.isEmpty() && !directory.endsWith("/")) {
            directory += "/";
        }
        
        // Create path and file objects
        Path fullPath = resolvePath(Paths.get(directory, fileName).toString());
        File file = fullPath.toFile();
        
        // Set output values
        getAttribute("fileObj").setValue(file);
        getAttribute("fullPath").setValue(fullPath.toString());
        getAttribute("exists").setValue(file.exists());
    }

    static Path resolvePath(String filePath) {
        Path path = Paths.get(filePath);
        if (!path.isAbsolute()) {
            path = LoomSettings.userDirectoryPath().resolve(path);
        }
        return path.toAbsolutePath().normalize();
    }
}
