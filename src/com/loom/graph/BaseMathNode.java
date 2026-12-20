package com.loom.graph;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public abstract class BaseMathNode extends Node {
    {
        nodeDescription = "Base for numeric operation nodes with a shared Double output terminal and Math category; subclasses compute the result.";
    }

    public BaseMathNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_MATH;

        addAttribute(new Attribute(this, Double.class, "output", IOState.OUTPUT, true));
    }

    protected void setOutput(double result) {
        getAttribute("output").setValue(result);
    }
}