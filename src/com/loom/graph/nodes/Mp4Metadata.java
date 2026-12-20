package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;

import com.loom.MP4MetadataUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class Mp4Metadata extends Node {
    {
        nodeDescription = "Reads metadata from an existing MP4 file through MP4MetadataUtil and returns it as text, with errors for missing or unreadable files.";
    }


    public Mp4Metadata(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "file-path", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "metadata", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));

    }

    @Override
    public void execute() {
        String filePath = getAttribute("file-path").getValue().toString();
        File file = new File(filePath);
        
        if(file.exists()) {
            try {
                String metadata = MP4MetadataUtil.getMetadata(filePath);
                getAttribute("metadata").setValue(metadata);
                getAttribute("error").setValue("");
            } catch (IOException e) {
                String errorMsg = "Error reading metadata: " + e.getMessage();
                getAttribute("metadata").setValue("");
                getAttribute("error").setValue(errorMsg);
            }
        } else {
            String errorMsg = "File does not exist: " + filePath;
            getAttribute("metadata").setValue("");
            getAttribute("error").setValue(errorMsg);
        }
    }


}