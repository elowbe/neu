package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class StringExtractPhraseNode extends BaseStringOperationNode {
    {
        nodeDescription = "Extracts the text between the first startPhrase and the following endPhrase, optionally including delimiters. Empty delimiters mean the string boundary; missing delimiters return an empty string.";
    }

    public StringExtractPhraseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "startPhrase", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "endPhrase", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "includeDelimiters", IOState.INPUT, false));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        String startPhrase = (String) getAttribute("startPhrase").getValue();
        String endPhrase = (String) getAttribute("endPhrase").getValue();
        Boolean includeDelimiters = (Boolean) getAttribute("includeDelimiters").getValue();

        if (input == null || (startPhrase == null && endPhrase == null)) {
            setOutput(null);
            return;
        }

        startPhrase = startPhrase == null ? "" : startPhrase;
        endPhrase = endPhrase == null ? "" : endPhrase;
        
        int startIndex = startPhrase.isEmpty() ? 0 : input.indexOf(startPhrase);
        int endIndex;
        
        if (endPhrase.isEmpty()) {
            endIndex = input.length();
        } else {
            endIndex = input.indexOf(endPhrase, startIndex + startPhrase.length());
            if (endIndex == -1) {
                setOutput("");
                return;
            }
        }

        if (startIndex == -1) {
            setOutput("");
            return;
        }

        if (includeDelimiters != null && includeDelimiters) {
            setOutput(input.substring(startIndex, endPhrase.isEmpty() ? endIndex : endIndex + endPhrase.length()));
        } else {
            setOutput(input.substring(startIndex + startPhrase.length(), endIndex));
        }
    }
}