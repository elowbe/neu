package com.loom.graph.nodes;
import java.util.HashMap;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class HeadersToHashMapNode extends Node {
    {
        nodeDescription = "Parses whitespace-separated name:value header pairs into a HashMap. Values containing whitespace or additional colons are not preserved by this simple parser.";
    }

    public HeadersToHashMapNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "headers", IOState.INPUT, true));
        addAttribute(new Attribute(this, HashMap.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String headersStr = getAttribute("headers").getValue().toString();
        if (headersStr == null || headersStr.isEmpty()) {
            getAttribute("output").setValue(null);
            return;
        }
        String[] headerPairs = headersStr.split("\\s+");
        HashMap<String, String> headersMap = new HashMap<>();
        for (String pair : headerPairs) {
            String[] keyValue = pair.split(":");
            if (keyValue.length == 2) {
                headersMap.put(keyValue[0].trim(), keyValue[1].trim());
            }
        }
        getAttribute("output").setValue(headersMap);
    }
}