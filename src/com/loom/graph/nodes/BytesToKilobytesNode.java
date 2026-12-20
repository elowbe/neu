package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class BytesToKilobytesNode extends Node {
    {
        nodeDescription = "Divides a byte count by 1024 and outputs the resulting kilobyte count.";
    }

    public BytesToKilobytesNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "bytes", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "kilobytes", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Double bytes = (Double) getAttribute("bytes").getValue();
        if (bytes != null) {
            double kilobytes = bytes / 1024;
            getAttribute("kilobytes").setValue(kilobytes);
        } else {
            getAttribute("kilobytes").setValue(null);
        }
    }
}