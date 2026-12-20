package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StringNewlineJoinNode extends Node {
    {
        nodeDescription = "Joins string1 and string2 with one newline character; returns null if either is missing.";
    }

    public StringNewlineJoinNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "string1", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "string2", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "joinedString", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String str1 = (String) getAttribute("string1").getValue();
        String str2 = (String) getAttribute("string2").getValue();

        if (str1 != null && str2 != null) {
            String result = str1 + "\n" + str2;
            getAttribute("joinedString").setValue(result);
        } else {
            getAttribute("joinedString").setValue(null);
        }
    }
}