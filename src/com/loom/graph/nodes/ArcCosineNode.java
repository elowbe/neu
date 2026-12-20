package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "acos", "arccos", "inverse cosine", "cos^-1" })
public class ArcCosineNode extends BaseMathNode {
    {
        nodeDescription = "Returns the inverse cosine (arccosine) of value as an angle in radians from 0 to pi using Math.acos; NaN when value is outside -1 to 1 or missing. Use ToDegrees for degrees.";
    }

    public ArcCosineNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        setOutput(Math.acos(number("value")));
    }

    private double number(String label) {
        Object value = getAttribute(label).getValue();
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return value == null ? Double.NaN : Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
