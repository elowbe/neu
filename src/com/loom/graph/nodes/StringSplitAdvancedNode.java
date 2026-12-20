package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class StringSplitAdvancedNode extends BaseStringOperationNode {
    {
        nodeDescription = "Splits text with a Java regex delimiter and optional split limit, then optionally trims each result and removes empty strings; outputs String[].";
    }

    public StringSplitAdvancedNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "delimiter", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "limit", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "trimResults", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ignoreEmptyStrings", IOState.INPUT, false));
        addAttribute(new Attribute(this, String[].class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        String delimiter = (String) getAttribute("delimiter").getValue();
        Integer limit = (Integer) getAttribute("limit").getValue();
        Boolean trimResults = (Boolean) getAttribute("trimResults").getValue();
        Boolean ignoreEmptyStrings = (Boolean) getAttribute("ignoreEmptyStrings").getValue();

        if (input != null && delimiter != null) {
            String[] result;
            if (limit != null) {
                result = input.split(delimiter, limit);
            } else {
                result = input.split(delimiter);
            }

            if (trimResults != null && trimResults) {
                for (int i = 0; i < result.length; i++) {
                    result[i] = result[i].trim();
                }
            }

            if (ignoreEmptyStrings != null && ignoreEmptyStrings) {
                result = java.util.Arrays.stream(result)
                    .filter(s -> !s.isEmpty())
                    .toArray(String[]::new);
            }

            getAttribute("output").setValue(result);
        } else {
            getAttribute("output").setValue(null);
        }
    }
}