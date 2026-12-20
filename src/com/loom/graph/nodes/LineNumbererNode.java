package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class LineNumbererNode extends Node {
    {
        nodeDescription = "Prefixes each input line with its zero-based or one-based line number and a colon, returning the numbered text.";
    }

    public LineNumbererNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "inputText", IOState.INPUT, true));
        Attribute startAtZero = new Attribute(this, Boolean.class, "startAtZero", IOState.INPUT, false);
        startAtZero.setValue(Boolean.FALSE);
        addAttribute(startAtZero);
        addAttribute(new Attribute(this, String.class, "outputText", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String inputText = (String) getAttribute("inputText").getValue();
        if (inputText != null) {
            boolean startAtZero = Boolean.TRUE.equals(getAttribute("startAtZero").getValue());
            String[] lines = inputText.split("\n");
            StringBuilder outputBuilder = new StringBuilder();
            for (int i = 0; i < lines.length; i++) {
                int lineNumber = startAtZero ? i : (i + 1);
                outputBuilder.append(lineNumber).append(": ").append(lines[i]).append("\n");
            }
            getAttribute("outputText").setValue(outputBuilder.toString());
        } else {
            getAttribute("outputText").setValue(null);
        }
    }
}