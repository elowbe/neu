package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.neo.ImageMaskDisplay;

/**
 * UIImageMaskNode creates an ImageMaskDisplay allowing users to paint a solid
 * color mask over an input image. It exposes RGB sliders, a brush radius
 * slider, and a Submit button. On submit, it outputs the mask and parameters.
 */
public class UiImageMaskNode extends BaseUINode {
    {
        nodeDescription = "Creates an interactive image-mask painter with adjustable brush radius and RGB color; submitting publishes the painted mask and current brush settings.";
    }


	public UiImageMaskNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));

		addAttribute(new Attribute(this, Number.class, "radius", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "r", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "g", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "b", IOState.INPUT, false));

		addAttribute(new Attribute(this, BufferedImage.class, "mask", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "outRadius", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "outR", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "outG", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "outB", IOState.OUTPUT, false));

		setAttributeValue("width", 512);
		setAttributeValue("height", 512);
		setAttributeValue("radius", 20);
		setAttributeValue("r", 255);
		setAttributeValue("g", 0);
		setAttributeValue("b", 0);
		category = "UI";
	}

	@Override
	public void execute() {
		BufferedImage image = getAttributeValueAs("image", BufferedImage.class);
		Number wNum = getAttributeValueAs("width", Number.class);
		Number hNum = getAttributeValueAs("height", Number.class);
		int w = wNum != null ? wNum.intValue() : 512;
		int h = hNum != null ? hNum.intValue() : 512;

		ImageMaskDisplay display = new ImageMaskDisplay(getGraphicsPanel(), w, h, image);
		Number r0 = getAttributeValueAs("radius", Number.class);
		if (r0 != null) display.setBrushRadius(Math.max(1, r0.intValue()));
		Number r = getAttributeValueAs("r", Number.class);
		Number g = getAttributeValueAs("g", Number.class);
		Number b = getAttributeValueAs("b", Number.class);
		int rr = r != null ? r.intValue() : 255;
		int gg = g != null ? g.intValue() : 0;
		int bb = b != null ? b.intValue() : 0;
		display.setColor(rr, gg, bb);

		display.submitCallback = (mask, R, G, B, radius) -> {
			try {
				getAttribute("mask").setValue(mask);
				getAttribute("outRadius").setValue(radius);
				getAttribute("outR").setValue(R);
				getAttribute("outG").setValue(G);
				getAttribute("outB").setValue(B);
			} catch (Throwable t) {
			}
		};

		getGraph().createdDisplays.add(display);
		setUIOutput(display);
		getAttribute("_sync").setValue("");
		super.execute();
		while (getGraph().isRunning && display.isDestroyed() == false) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
		}
	}
}


