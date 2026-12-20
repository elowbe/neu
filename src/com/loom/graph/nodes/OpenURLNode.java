package com.loom.graph.nodes;

import java.awt.Desktop;
import java.net.URI;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class OpenURLNode extends BaseMacroNode {
    {
        nodeDescription = "Opens a URI in the system's default web browser and returns success and a message.";
    }

    public OpenURLNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String url = (String) getAttribute("url").getValue();
        if (url != null && !url.isEmpty()) {
            try {
                Desktop.getDesktop().browse(new URI(url));
                setResult(true, "URL opened successfully: " + url);
            } catch (Exception e) {
                setResult(false, "Error opening URL: " + e.getMessage());
            }
        } else {
            setResult(false, "No URL provided");
        }
    }
}