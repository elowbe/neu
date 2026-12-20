package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for proper function
import java.io.File;
import java.util.stream.Collectors;
import java.util.Arrays;
import java.util.List;
@Deprecated
public class DirectoryFileListNode extends Node {
    {
        nodeDescription = "Legacy directory listing that returns newline-separated absolute paths for immediate entries, optionally including hidden entries and filtering by comma-separated extensions.";
    }

    public DirectoryFileListNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "includeHidden", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "acceptedExtensions", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "fileList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String dirPath = (String) getAttribute("directoryPath").getValue();
        Boolean includeHidden = (Boolean) getAttribute("includeHidden").getValue();
        String acceptedExtensions = (String) getAttribute("acceptedExtensions").getValue();
        if (includeHidden == null) includeHidden = false;

        if (dirPath == null || dirPath.trim().isEmpty()) {
            getAttribute("error").setValue("Directory path cannot be empty");
            getAttribute("fileList").setValue(null);
            return;
        }

        File directory = new File(dirPath);
        if (!directory.exists() || !directory.isDirectory()) {
            getAttribute("error").setValue("Invalid directory path");
            getAttribute("fileList").setValue(null);
            return;
        }
        
        final boolean b = includeHidden;
        
        // Parse accepted extensions if provided
        List<String> extensionList = null;
        if (acceptedExtensions != null && !acceptedExtensions.trim().isEmpty()) {
            extensionList = Arrays.stream(acceptedExtensions.split(","))
                .map(String::trim)
                .map(ext -> ext.startsWith(".") ? ext.toLowerCase() : "." + ext.toLowerCase())
                .collect(Collectors.toList());
        }
        final List<String> finalExtensionList = extensionList;
        
        try {
            String fileList = Arrays.stream(directory.listFiles())
                .filter(file -> b || !file.isHidden())
                .filter(file -> {
                    if (finalExtensionList == null || finalExtensionList.isEmpty()) {
                        return true; // No extension filter, include all files
                    }
                    String fileName = file.getName().toLowerCase();
                    return finalExtensionList.stream().anyMatch(fileName::endsWith);
                })
                .map(File::getName)
                .collect(Collectors.joining(","));

            getAttribute("fileList").setValue(fileList);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error reading directory: " + e.getMessage());
            getAttribute("fileList").setValue(null);
        }
    }
}