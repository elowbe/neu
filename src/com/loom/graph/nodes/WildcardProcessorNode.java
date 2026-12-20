package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports
import java.util.Random;
import com.loom.WildcardStringProcessor;
@Deprecated
public class WildcardProcessorNode extends Node {
    {
        nodeDescription = "Expands wildcard text through WildcardStringProcessor, including random alternatives supported by that processor, and returns the expanded string.";
    }

    private static final Random random = new Random();
    
    public WildcardProcessorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String input = getAttribute("input").getValue().toString();
        
        if (input == null) {
            getAttribute("output").setValue(null);
            return;
        }

        String result = WildcardStringProcessor.processString(input);
        getAttribute("output").setValue(result);
    }

    private String processRecursive(String input) {
        int start = input.indexOf("{");
        int end = input.indexOf("}", start);

        if (start == -1 || end == -1) {
            return input;
        }

        String before = input.substring(0, start);
        String after = input.substring(end + 1);
        String[] options = input.substring(start + 1, end).split("\\|");

        String chosenOption = options[(int)(Math.random() * options.length)];

        return processRecursive(before + chosenOption + after);
    }
}