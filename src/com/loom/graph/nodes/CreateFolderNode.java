package com.loom.graph.nodes;

import java.io.File;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class CreateFolderNode extends BaseMacroNode {
    {
        nodeDescription = "Creates a folder and missing parent folders with mkdirs, reporting success or failure; an already existing path is reported as unsuccessful.";
    }

    public CreateFolderNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "folderPath", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String folderPath = (String) getAttribute("folderPath").getValue();
        if (folderPath != null && !folderPath.isEmpty()) {
            File folder = new File(folderPath);
            if (!folder.exists()) {
                boolean success = folder.mkdirs();
                if (success) {
                    setResult(true, "Folder created successfully: " + folderPath);
                } else {
                    setResult(false, "Failed to create folder: " + folderPath);
                }
            } else {
                setResult(false, "Folder already exists: " + folderPath);
            }
        } else {
            setResult(false, "No folder path provided");
        }
    }
}