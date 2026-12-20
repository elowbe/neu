package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "format", "sprintf", "printf" })
public class StringFormatNode extends BaseStringOperationNode {
    {
        nodeDescription = "Applies Java String.format to format and an Object[] argument array and returns the formatted text, or null on formatting failure.";
    }

    public StringFormatNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "format", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object[].class, "args", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String format = (String) getAttribute("format").getValue();
        Object[] args = (Object[]) getAttribute("args").getValue();

        if (format != null && args != null) {
            try {
                setOutput(String.format(format, args));
            } catch (Exception e) {
                System.err.println("Error formatting string: " + e.getMessage());
                setOutput(null);
            }
        } else {
            setOutput(null);
        }
    }
}