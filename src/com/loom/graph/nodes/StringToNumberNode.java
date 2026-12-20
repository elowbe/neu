package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "parse number", "parseInt", "parseFloat", "to number" })
public class StringToNumberNode extends Node {
    {
        nodeDescription = "Parses trimmed text as an Integer, Double, or Float according to type (int, double, float), reporting unsupported types or invalid numeric text.";
    }

    public StringToNumberNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "type", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "output", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String input = getAttributeValueAs("input", String.class);
        String type = getAttributeValueAs("type", String.class);

        if (input == null || input.trim().isEmpty()) {
            setError("Input string is required");
            return;
        }

        if (type == null) {
            setError("Type is required (use 'int', 'double', or 'float')");
            return;
        }

        try {
            input = input.trim();
            Number result = null;

            switch (type.toLowerCase()) {
                case "int":
                    result = Integer.parseInt(input);
                    break;
                
                case "double":
                    result = Double.parseDouble(input);
                    break;
                
                case "float":
                    result = Float.parseFloat(input);
                    break;
                
                default:
                    setError("Invalid type. Use 'int', 'double', or 'float'");
                    return;
            }

            setAttributeValue("output", result);
            setAttributeValue("error", null);

        } catch (NumberFormatException e) {
            setError("Invalid number format: " + input);
        } catch (Exception e) {
            setError("Error converting string to number: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("output", null);
        setAttributeValue("error", message);
    }
}