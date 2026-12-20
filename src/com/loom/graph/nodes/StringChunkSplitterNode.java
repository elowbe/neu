package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StringChunkSplitterNode extends Node {
    {
        nodeDescription = "Splits text into consecutive substrings of at most charLimit UTF-16 characters and returns them in a JSONArray; does not preserve word boundaries.";
    }

    private JSONArray outputAttribute = new JSONArray();

    public StringChunkSplitterNode(Graph graph) {
        super(graph);
        
        addAttribute(new Attribute(this, String.class, "inputString", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "charLimit", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String inputString = getAttributeValueAs("inputString", String.class);
        Integer charLimit = getAttributeValueAs("charLimit", Integer.class);

        if (inputString == null || charLimit == null) {
            //setError("Input string or character limit is null");
            setAttributeValue("output", null);
            return;
        }

        if (charLimit <= 0) {
            //setError("Character limit must be positive");
            setAttributeValue("output", null);
            return;
        }

        List<String> chunks = new ArrayList<>();
        int length = inputString.length();

        for (int i = 0; i < length; i += charLimit) {
            int end = Math.min(i + charLimit, length);
            String chunk = inputString.substring(i, end);
            chunks.add(chunk);
        }

        setAttributeValue("output", new JSONArray(chunks.toArray()));
    }
}