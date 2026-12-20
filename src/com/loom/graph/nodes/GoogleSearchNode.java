package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for proper function
import java.awt.Desktop;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class GoogleSearchNode extends Node {
    {
        nodeDescription = "Opens a Google search for searchQuery in the system's default web browser and reports whether launching the browser succeeded; does not return search results.";
    }

    public GoogleSearchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "searchQuery", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String searchQuery = (String) getAttribute("searchQuery").getValue();
        
        if (searchQuery == null || searchQuery.trim().isEmpty()) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Search query cannot be empty");
            return;
        }

        try {
            String encodedQuery = URLEncoder.encode(searchQuery, StandardCharsets.UTF_8.toString());
            String searchUrl = "https://www.google.com/search?q=" + encodedQuery;
            
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(new URI(searchUrl));
                getAttribute("success").setValue(true);
                getAttribute("error").setValue(null);
            } else {
                getAttribute("success").setValue(false);
                getAttribute("error").setValue("Desktop browsing not supported on this system");
            }
        } catch (Exception e) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Error opening browser: " + e.getMessage());
        }
    }
}