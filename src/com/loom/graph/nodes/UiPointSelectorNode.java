package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.PointSelectorDisplay;

public class UiPointSelectorNode extends BaseUINode {
    {
        nodeDescription = "Creates an image-based point-selection UI with configurable size and an optional JSONObject default selection; publishes the current selection through value.";
    }


    public UiPointSelectorNode(Graph graph) {
        super(graph, true);
        addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "default-value", IOState.INPUT, false));

        addAttribute(new Attribute(this, Object.class, "value", IOState.OUTPUT, false));
        setAttributeValue("width", 512);
        setAttributeValue("height", 384);
        category = "UI";
    }

    @Override
    public void execute() {
        BufferedImage img = getAttributeValueAs("image", BufferedImage.class);
        Number wNum = getAttributeValueAs("width", Number.class);
        Number hNum = getAttributeValueAs("height", Number.class);
        int w = wNum != null ? wNum.intValue() : 512;
        int h = hNum != null ? hNum.intValue() : 384;

        PointSelectorDisplay display = new PointSelectorDisplay(getGraphicsPanel(), img, w, h);

        Object def = getAttribute("default-value").getValue();
        if (def instanceof JSONObject) {
            display.setValue(def);
        }

        getGraph().createdDisplays.add(display);
        setUIOutput(display);

        super.execute();
    }
}


