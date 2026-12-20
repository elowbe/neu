package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "concat", "concatenate", "append" })
public class StringAppendNode extends BaseStringOperationNode {
    {
        nodeDescription = "Concatenates string1 and string2 without a separator; returns null if either input is missing.";
    }

    public StringAppendNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "string1", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "string2", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String str1 = (String) getAttribute("string1").getValue().toString();
        String str2 = (String) getAttribute("string2").getValue().toString();
        if (str1 != null && str2 != null) {
            setOutput(str1 + str2);
        } else {
            setOutput(null);
        }
    }
}