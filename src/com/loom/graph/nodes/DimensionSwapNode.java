package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DimensionSwapNode extends Node {
    {
        nodeDescription = "Outputs integer width and height, exchanging them when swap is true and preserving their order when false.";
    }

    public DimensionSwapNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "swap", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "outputWidth", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "outputHeight", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
    	Number width = getAttributeValueAs("width", Number.class);
    	Number height = getAttributeValueAs("height", Number.class);
        Boolean swap = (Boolean) getAttribute("swap").getValue();

        if (width == null || height == null || swap == null) {
            getAttribute("outputWidth").setValue(null);
            getAttribute("outputHeight").setValue(null);
            return;
        }

        if (swap) {
            getAttribute("outputWidth").setValue(height.intValue());
            getAttribute("outputHeight").setValue(width.intValue());
        } else {
            getAttribute("outputWidth").setValue(width.intValue());
            getAttribute("outputHeight").setValue(height.intValue());
        }
    }
}