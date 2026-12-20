package com.loom.graph.nodes;

import com.jinteractive.gui.Column;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.RepeatableNode;

public class ScrollToEnd extends Node {
    {
        nodeDescription = "Scrolls the supplied UI Column to its end by calling Column.end().";
    }

    public ScrollToEnd(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Column.class, "column", IOState.INPUT, true));
       
    }

    @Override
    public void execute() {
       Column node = getAttributeValueAs("column", Column.class);
       node.end();
    }

}