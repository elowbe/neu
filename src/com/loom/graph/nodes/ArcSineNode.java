package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "asin", "arcsin", "inverse sine", "sin^-1" })
public class ArcSineNode extends BaseMathNode {
    {
        nodeDescription = "Returns the inverse sine (arcsine) of value as an angle in radians from -pi/2 to pi/2 using Math.asin; NaN when value is outside -1 to 1 or missing. Use ToDegrees for degrees.";
    }

    public ArcSineNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        setOutput(Math.asin(number("value")));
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
