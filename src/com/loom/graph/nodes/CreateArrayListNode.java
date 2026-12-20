package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports needed for proper function
import java.util.ArrayList;

public class CreateArrayListNode extends Node {
    {
        nodeDescription = "Creates and outputs a new empty mutable Java ArrayList on each execution.";
    }

    public CreateArrayListNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, ArrayList.class, "newList", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        ArrayList<Object> list = new ArrayList<>();
        getAttribute("newList").setValue(list);
    }
}