package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StringLengthLimiterNode extends Node {
    {
        nodeDescription = "Keeps at most maxLength leading characters and returns whether truncation occurred; negative maxLength is treated as zero.";
    }

    public StringLengthLimiterNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "inputString", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "maxLength", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputString", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "wasTruncated", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("inputString").getValue();
        Integer maxLength = getAttributeValueAs("maxLength", Integer.class);

        if (input == null || maxLength == null) {
            getAttribute("outputString").setValue(null);
            getAttribute("wasTruncated").setValue(null);
            return;
        }

        if (maxLength < 0) {
            maxLength = 0;
        }

        boolean truncated = input.length() > maxLength;
        String result = truncated ? input.substring(0, maxLength) : input;

        getAttribute("outputString").setValue(result);
        getAttribute("wasTruncated").setValue(truncated);
    }
}