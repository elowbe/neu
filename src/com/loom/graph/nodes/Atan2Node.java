package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "arctan2", "atan2", "two-argument arctangent", "angle of point", "angle of vector", "heading", "bearing" })
public class Atan2Node extends BaseMathNode {
    {
        nodeDescription = "Returns the angle in radians from -pi to pi between the positive x axis and the point (x, y) using Math.atan2(y, x), so the quadrant is correct; NaN when an input is missing. Use ToDegrees for degrees.";
    }

    public Atan2Node(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "x", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        setOutput(Math.atan2(number("y"), number("x")));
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
