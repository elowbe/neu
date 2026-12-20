package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
public class HexColorNode extends Node {
    {
        nodeDescription = "Converts a #RRGGBB hexadecimal color string to a packed RGB integer without an alpha channel.";
    }

    public HexColorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "color", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "rgbValue", IOState.OUTPUT, false));
    }

    public void execute() {
        String color = getAttributeValueAs("color", String.class);
        if (color != null) {
            int rgbValue = parseHexToRgb(color);
            getAttribute("rgbValue").setValue(rgbValue);
        } else {
            getAttribute("rgbValue").setValue(null);
        }
    }

    private int parseHexToRgb(String hexColor) {
        // Remove the '#' symbol
        hexColor = hexColor.substring(1);

        // Convert from hexadecimal to RGB
        int r = Integer.parseInt(hexColor.substring(0, 2), 16);
        int g = Integer.parseInt(hexColor.substring(2, 4), 16);
        int b = Integer.parseInt(hexColor.substring(4, 6), 16);

        return (r << 16) | (g << 8) | b;
    }
}