package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.neo.DragDropDisplay;

/**
 * Creates a DragDropDisplay that previews dropped files and outputs the last
 * dropped file path as its value. Respects parent layout via BaseUINode and
 * participates in the valuable pipeline.
 */
public class UiDragDropNode extends BaseUINode {
    {
        nodeDescription = "Creates a sized drag-and-drop UI area and exposes its accepted value through the inherited value output while the graph runs.";
    }


    public UiDragDropNode(Graph graph) {
        super(graph, true);
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
        getAttribute("width").setValue(320);
        getAttribute("height").setValue(200);
        category = "UI";
    }

    @Override
    public void execute() {
        Number wIn = getAttributeValueAs("width", Number.class);
        Number hIn = getAttributeValueAs("height", Number.class);
        int w = wIn != null ? Math.max(64, wIn.intValue()) : 320;
        int h = hIn != null ? Math.max(48, hIn.intValue()) : 200;

        DragDropDisplay display = new DragDropDisplay(getGraphicsPanel(), getCamera(), w, h);
        setUIOutput(display);
        getGraph().createdDisplays.add(display);

        // Wire into BaseUINode valuable loop and attach to parent
        getAttribute("_sync").setValue("");
        super.execute();

        while (getGraph().isRunning && display.isDestroyed() == false) {
            try { Thread.sleep(10); } catch (InterruptedException e) { e.printStackTrace(); }
        }
    }
}


