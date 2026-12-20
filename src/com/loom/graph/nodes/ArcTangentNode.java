package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMathNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.NodeAliases;

@NodeAliases({ "atan", "arctan", "inverse tangent", "tan^-1" })
public class ArcTangentNode extends BaseMathNode {
    {
        nodeDescription = "Returns the inverse tangent (arctangent) of value as an angle in radians from -pi/2 to pi/2 using Math.atan; NaN when value is missing. For the angle of a point (x, y) in every quadrant use Atan2.";
    }

    public ArcTangentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Double.class, "value", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        setOutput(Math.atan(number("value")));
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
