package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class MarkdownCodeExtractorNode extends Node {
    {
        nodeDescription = "Splits the code input on triple-backtick fences and writes the last fenced segment plus following text back into the same input terminal; returns null there when no fence pair exists. It declares no output terminal.";
    }

    public MarkdownCodeExtractorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "code", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String code = getAttributeValueAs("code", String.class);
        if (code != null) {
            // Split the code by triple backticks
            String[] lines = code.split("\\`\\`\\`");
            if (lines.length >= 3) {
                // Join the last two lines as the extracted code
                code = lines[lines.length - 2] + "\n" + lines[lines.length - 1];
                getAttribute("code").setValue(code);
            } else {
                getAttribute("code").setValue(null);
            }
        } else {
            getAttribute("code").setValue(null);
        }
    }
}