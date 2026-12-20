package com.loom.graph.nodes;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class OpenFileNode extends BaseMacroNode {
    {
        nodeDescription = "Opens a local file with the operating system's associated application and reports launch success or an error.";
    }

    public OpenFileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String filePath = (String) getAttribute("filePath").getValue();
        if (filePath != null && !filePath.isEmpty()) {
            try {
                File file = new File(filePath);
                Desktop.getDesktop().open(file);
                setResult(true, "File opened successfully: " + filePath);
            } catch (IOException e) {
                setResult(false, "Error opening file: " + e.getMessage());
            }
        } else {
            setResult(false, "No file path provided");
        }
    }
}