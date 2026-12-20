package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FahrenheitToCelsiusNode extends BaseMathNode {
    {
        nodeDescription = "Converts Fahrenheit to Celsius using (fahrenheit-32)*5/9 and outputs a Double.";
    }

    public FahrenheitToCelsiusNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "fahrenheit", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        Double fahrenheit =  Double.valueOf(getAttribute("fahrenheit").getValue().toString());
        if (fahrenheit != null) {
            setOutput((fahrenheit - 32) * 5 / 9);
        } else {
            setOutput(Double.NaN);
        }
    }
}