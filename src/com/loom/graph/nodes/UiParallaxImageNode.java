package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.ParallaxImageDisplay;

/**
 * UiParallaxImageNode
 *
 * UI node that renders a color image with depth-based parallax, shifting
 * vertically as the referenced scrollColumn scrolls.
 */
public class UiParallaxImageNode extends BaseUINode {
    {
        nodeDescription = "Embeds a scroll-driven parallax display using color/depth images and an optional scrolling Display as the motion source.";
    }


    public UiParallaxImageNode(Graph graph) {
        super(graph, false);
        addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "scrollColumn", IOState.INPUT, false));
        category = "UI";
    }

    @Override
    public void execute() {
        BufferedImage color = getAttributeValueAs("color-image", BufferedImage.class);
        BufferedImage depth = getAttributeValueAs("depth-image", BufferedImage.class);
        Object scrollInput = getAttribute("scrollColumn").getValue();
        Display scrollDisplay = (scrollInput instanceof Display) ? (Display) scrollInput : null;

        ParallaxImageDisplay display = new ParallaxImageDisplay(getGraphicsPanel(), color, depth, scrollDisplay);

        getGraph().createdDisplays.add(display);
        setUIOutput(display);

        super.execute();
//        while (getGraph().isRunning && display.isDestroyed() == false) {
//            try {
//                // Keep display images refreshed in case inputs change upstream
//                BufferedImage c = getAttributeValueAs("color-image", BufferedImage.class);
//                BufferedImage d = getAttributeValueAs("depth-image", BufferedImage.class);
//                Object si = getAttribute("scrollColumn").getValue();
//                Display sd = (si instanceof Display) ? (Display) si : null;
//                display.setImages(c, d);
//                display.setScrollDisplay(sd);
//                Thread.sleep(16);
//            } catch (InterruptedException e) {
//                Thread.currentThread().interrupt();
//                break;
//            } catch (Throwable ignore) {
//            }
//        }
    }
}


