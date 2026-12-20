package com.loom.graph.nodes;

import java.io.File;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FileExtensionNode extends BaseMacroNode {
    {
        nodeDescription = "Extracts the filename suffix after its last dot from a File or path-like value, without the leading dot; returns an empty string when no extension is present.";
    }

    public FileExtensionNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "extension", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object input = getAttribute("input").getValue();
        String fileName = null;
        
        // Handle different input types
        if (input instanceof File) {
            fileName = ((File) input).getName();
        } else if (input instanceof String) {
            // If it's a string, it could be a file path
            File f = new File(input.toString());
            fileName = f.getName();
        } else {
            // If it's not a File or String, try to convert to String and treat as path
            fileName = new File(input.toString()).getName();
        }
        
        // Extract extension without the dot
        String extension = "";
        if (fileName != null && fileName.contains(".")) {
            int lastDotIndex = fileName.lastIndexOf('.');
            if (lastDotIndex > 0 && lastDotIndex < fileName.length() - 1) {
                extension = fileName.substring(lastDotIndex + 1);
            }
        }
        
        setAttribute("extension", extension);
    }
} 