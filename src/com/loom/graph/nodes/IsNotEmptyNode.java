package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class IsNotEmptyNode extends Node {
    {
        nodeDescription = "Returns true when the input string is nonnull and contains at least one non-whitespace character.";
    }

    public IsNotEmptyNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "isNotEmpty", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue().toString();
        
        boolean isNotEmpty = false;
        if (input != null) {
            isNotEmpty = !input.trim().isEmpty();
        }
        
        getAttribute("isNotEmpty").setValue(isNotEmpty);
    }
}