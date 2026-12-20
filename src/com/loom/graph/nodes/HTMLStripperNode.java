package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.util.regex.Pattern;

public class HTMLStripperNode extends Node {
    {
        nodeDescription = "Removes HTML tags with a regular expression, collapses whitespace, and decodes a small fixed set of common HTML entities into plain text.";
    }

    public HTMLStripperNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "inputHTML", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "strippedText", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("inputHTML").getValue();
        
        if (input == null) {
            getAttribute("strippedText").setValue(null);
            return;
        }

        // Remove all HTML tags
        String stripped = input.replaceAll("<[^>]*>", "");
        // Replace multiple whitespace with single space
        stripped = stripped.replaceAll("\\s+", " ");
        // Remove leading and trailing whitespace
        stripped = stripped.trim();
        // Decode common HTML entities
        stripped = stripped.replaceAll("&amp;", "&")
                         .replaceAll("&lt;", "<")
                         .replaceAll("&gt;", ">")
                         .replaceAll("&quot;", "\"")
                         .replaceAll("&apos;", "'")
                         .replaceAll("&nbsp;", " ");

        getAttribute("strippedText").setValue(stripped);
    }
}