package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "substring", "slice", "substr" })
public class StringSubstringNode extends BaseStringOperationNode {
    {
        nodeDescription = "Returns the substring from zero-based startIndex through exclusive endIndex, or through the end when endIndex is absent; indices must be valid Java string offsets.";
    }

    public StringSubstringNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "startIndex", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "endIndex", IOState.INPUT, false));
    }

    @Override
    public void execute() {
        String input = getAttributeValueAs("input", String.class);;
		Integer startIndex = getAttributeValueAs("startIndex", Integer.class);
        Integer endIndex = getAttributeValueAs("endIndex", Integer.class);
        if (input != null && startIndex != null) {
            if (endIndex != null) {
                setOutput(input.substring(startIndex, endIndex));
            } else {
                setOutput(input.substring(startIndex));
            }
        } else {
            setOutput(null);
        }
    }
}