package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StringDimensionSplitterNode extends Node {
    {
        nodeDescription = "Splits dimensionString using delimiter as a Java regular expression, requires exactly two parts, and parses them as integer outputs.";
    }

    public StringDimensionSplitterNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "dimensionString", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "delimiter", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "firstNumber", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "secondNumber", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("dimensionString").getValue();
        String delimiter = (String) getAttribute("delimiter").getValue();

        if (input == null || delimiter == null) {
            getAttribute("error").setValue("Input string or delimiter is null");
            getAttribute("firstNumber").setValue(null);
            getAttribute("secondNumber").setValue(null);
            return;
        }

        try {
            String[] parts = input.split(delimiter);
            if (parts.length != 2) {
                getAttribute("error").setValue("Invalid format: Expected exactly two numbers");
                getAttribute("firstNumber").setValue(null);
                getAttribute("secondNumber").setValue(null);
                return;
            }

            Integer firstNum = Integer.parseInt(parts[0].trim());
            Integer secondNum = Integer.parseInt(parts[1].trim());

            getAttribute("firstNumber").setValue(firstNum);
            getAttribute("secondNumber").setValue(secondNum);
            getAttribute("error").setValue(null);

        } catch (NumberFormatException e) {
            getAttribute("error").setValue("Invalid number format");
            getAttribute("firstNumber").setValue(null);
            getAttribute("secondNumber").setValue(null);
        }
    }
}