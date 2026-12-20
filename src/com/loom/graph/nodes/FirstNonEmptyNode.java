package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class FirstNonEmptyNode extends Node {
    {
        nodeDescription = "Returns the first of five inputs that is nonnull and, for strings, not blank. Zero, false, and empty non-string collections count as present.";
    }

    public FirstNonEmptyNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "input1", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "input2", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "input3", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "input4", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "input5", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object[] inputs = new Object[5];
        inputs[0] = getAttribute("input1").getValue();
        inputs[1] = getAttribute("input2").getValue();
        inputs[2] = getAttribute("input3").getValue();
        inputs[3] = getAttribute("input4").getValue();
        inputs[4] = getAttribute("input5").getValue();

        Object result = null;
        for (Object input : inputs) {
            if (input != null && (input instanceof String == false || !input.toString().isBlank())) {
                result = input;
                break;
            }
        }

        getAttribute("output").setValue(result);
    }
}